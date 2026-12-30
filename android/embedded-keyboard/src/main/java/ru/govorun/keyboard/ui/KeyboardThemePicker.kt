// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import android.content.SharedPreferences
import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.Check
import com.product.ui.ProductAlertDialog
import com.product.ui.ProductChoiceSheet
import com.product.ui.ProductModalSheet
import com.product.ui.ProductTokens
import com.product.ui.SettingsCells
import com.product.ui.SettingsSection
import com.product.ui.SettingsSliderRow
import com.product.ui.SettingsSwitchRow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.govorun.keyboard.*
import ru.govorun.keyboard.R
import ru.govorun.keyboard.editor.resize

private const val SYSTEM_COLOR = "dynamic"
private val themeModes = listOf("system" to "Как в системе", "light" to "Светлая", "dark" to "Тёмная")
internal val solidThemes = listOf(KeyboardStarterTheme.GRAPHITE, KeyboardStarterTheme.MINT, KeyboardStarterTheme.AZURE,
    KeyboardStarterTheme.PEONY, KeyboardStarterTheme.CASHMERE, KeyboardStarterTheme.FOREST,
    KeyboardStarterTheme.OCEAN, KeyboardStarterTheme.CHERRY, KeyboardStarterTheme.LAVENDER,
    KeyboardStarterTheme.SUNSET, KeyboardStarterTheme.HONEY, KeyboardStarterTheme.CORAL,
    KeyboardStarterTheme.TURQUOISE).map { it.id }
internal val contrastThemes = listOf(KeyboardStarterTheme.CONTRAST, KeyboardStarterTheme.CONTRAST_BLUE,
    KeyboardStarterTheme.CONTRAST_BURGUNDY).map { it.id }
internal val gradientThemes = listOf(KeyboardStarterTheme.IRIS.id, KeyboardStarterTheme.LAGOON.id,
    KeyboardStarterTheme.DUSK.id, KeyboardStarterTheme.AMETHYST.id, KeyboardStarterTheme.FLAME.id,
    KeyboardStarterTheme.AURORA.id, KeyboardStarterTheme.OPAL.id, KeyboardStarterTheme.MALACHITE.id,
    KeyboardStarterTheme.GARNET.id)
internal val otherThemes = mapOf("porcelain" to "Фарфор", "rose" to "Розовый", "green" to "Зелёный",
    "blue" to "Синий", "plum" to "Сливовый")
/** Font providers report a font either as font/ttf or as a plain binary file. */
private val FONT_TYPES = arrayOf("font/ttf", "font/otf", "application/octet-stream")


internal fun keyboardThemeName(id: String): String =
    KeyboardStarterTheme.find(id)?.displayName ?: otherThemes[id] ?: "Динамический цвет"

/** One corner radius for the whole keyboard, kept in the appearance settings like the plates. */
internal fun keyboardRadius(context: android.content.Context): Float =
    Appearance.prefs(context).getFloat("radius", KeyboardThemeStore.DEFAULT_RADIUS_DP)

/** The radius a pill key really draws with, in dp: half the key height, as the keyboard draws it. */
internal fun pillRadius(context: android.content.Context): Float {
    val density = context.resources.displayMetrics.density
    return KeyboardGeometry.rowHeight(density, context.resources) / 2 / density
}

/** The display name of any theme id, including a user theme stored on disk. */
internal fun keyboardThemeName(context: android.content.Context, id: String): String {
    if (!id.startsWith(USER_THEME_PREFIX)) return keyboardThemeName(id)
    val theme = KeyboardThemeStore.get(context).find(id.removePrefix(USER_THEME_PREFIX))
    return theme?.name ?: "Динамический цвет"
}

/** Only a fully read theme file says which fonts are still in use: a failed read deletes nothing. */
private fun pruneFonts(context: android.content.Context, store: KeyboardThemeStore) {
    val themes = store.readForPruning() ?: return
    KeyboardThemeFonts.prune(context, themes)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KeyboardThemePicker(
    mode: String,
    currentTheme: String,
    contours: Boolean,
    effect: RecordingEffect,
    birdOnLeft: Boolean,
    dynamicRole: DynamicColorRole,
    save: (SharedPreferences.Editor.() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var previewTheme by rememberSaveable { mutableStateOf<String?>(null) }
    var previewContours by rememberSaveable { mutableStateOf(contours) }
    var previewEffect by rememberSaveable { mutableStateOf(effect) }
    var previewRole by rememberSaveable { mutableStateOf(dynamicRole) }
    // The radius is one setting for the whole keyboard, so it opens on the appearance value.
    var previewRadius by rememberSaveable { mutableFloatStateOf(keyboardRadius(context)) }
    var showOtherColors by rememberSaveable { mutableStateOf(false) }
    val store = remember(context) { KeyboardThemeStore.get(context) }
    var userThemes by remember(context) { mutableStateOf(store.read()) }
    var menuTheme by remember { mutableStateOf<UserTheme?>(null) }
    var deletingTheme by remember { mutableStateOf<UserTheme?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var nameDraft by remember { mutableStateOf("") }
    var editTarget by remember { mutableStateOf<ThemeTarget?>(null) }
    // A theme made in this sheet is taken back if the sheet closes without saving it.
    var createdId by rememberSaveable { mutableStateOf<String?>(null) }
    var colorBeforeCreate by rememberSaveable { mutableStateOf(SYSTEM_COLOR) }
    val selectedTheme = currentTheme.ifEmpty { SYSTEM_COLOR }
    val open: (String) -> Unit = {
        previewContours = contours
        previewEffect = effect
        previewRole = dynamicRole
        previewRadius = keyboardRadius(context)
        editTarget = null
        previewTheme = it
    }
    fun rememberCreated(id: String) {
        createdId = id
        colorBeforeCreate = currentTheme.ifEmpty { SYSTEM_COLOR }
    }
    // A new theme copies the palette it started from and becomes active at once, as the + button promises.
    fun createTheme() {
        val id = "t" + System.currentTimeMillis().toString(36)
        val theme = UserTheme(id = id, name = "Моя тема ${userThemes.size + 1}".take(UserTheme.MAX_NAME),
            base = Appearance.baseTheme(context, selectedTheme))
        rememberCreated(id)
        userThemes = store.upsert(theme)
        save { putString("color", USER_THEME_PREFIX + id) }
        previewTheme = USER_THEME_PREFIX + id
    }
    fun duplicateTheme(theme: UserTheme) {
        val id = "t" + System.currentTimeMillis().toString(36)
        userThemes = store.upsert(theme.copy(id = id, name = (theme.name + " копия").take(UserTheme.MAX_NAME)))
    }
    fun deleteTheme(theme: UserTheme) {
        userThemes = store.remove(theme.id)
        if (selectedTheme == USER_THEME_PREFIX + theme.id) save { putString("color", SYSTEM_COLOR) }
        pruneFonts(context, store)
    }
    // An edit of the active theme changes no preference, so the keyboard is rebuilt here instead.
    fun refreshKeyboard() {
        KeyboardService.instance?.takeIf { it.surfaceInitialized }?.resize()
    }
    // Fonts of an abandoned draft are no longer referenced by any stored theme once the window closes.
    fun closeSheet() {
        previewTheme = null
        pruneFonts(context, store)
    }
    // Cancel takes back a theme made in this sheet, as if it had never been created.
    fun cancelSheet() {
        val dropped = createdId
        createdId = null
        previewRole = dynamicRole
        editTarget = null
        if (dropped != null) {
            userThemes = store.remove(dropped)
            save { putString("color", colorBeforeCreate) }
            refreshKeyboard()
        }
        closeSheet()
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        themeModes.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value || value == "system" && mode !in listOf("light", "dark"),
                onClick = { save { putString("mode", value) } },
                shape = SegmentedButtonDefaults.itemShape(index, themeModes.size),
                icon = {},
            ) { Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        ThemeHeading("Система")
        ThemeTile(SYSTEM_COLOR, mode, selectedTheme, Modifier.fillMaxWidth(), wide = true, open = open,
            dynamicRole = dynamicRole)
    }
    Column(verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        ThemeHeading("Цвета")
        val visibleOthers = if (showOtherColors) otherThemes.keys.toList()
            else listOf(selectedTheme).filter { it in otherThemes }
        ThemeTiles(solidThemes + visibleOthers, mode, selectedTheme, dynamicRole, open)
        TextButton(onClick = { showOtherColors = !showOtherColors }) {
            Text(if (showOtherColors) "Основные цвета" else "Ещё цвета")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        ThemeHeading("Градиенты")
        ThemeTiles(gradientThemes, mode, selectedTheme, dynamicRole, open)
    }
    Column(verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        if (userThemes.isNotEmpty()) {
            ThemeHeading("Свои темы")
            ThemeTiles(userThemes.map { USER_THEME_PREFIX + it.id }, mode, selectedTheme, dynamicRole, open) { id ->
                userThemes.firstOrNull { USER_THEME_PREFIX + it.id == id }?.let { menuTheme = it }
            }
        }
        // Forty themes is the stored limit: a tile beyond it would be dropped without a word.
        if (userThemes.size < UserTheme.MAX_THEMES) ThemeCreateTile(::createTheme)
    }
    menuTheme?.let { theme ->
        ProductChoiceSheet(
            title = theme.name,
            selected = null,
            options = if (userThemes.size >= UserTheme.MAX_THEMES) ThemeAction.entries - ThemeAction.DUPLICATE
                else ThemeAction.entries,
            optionLabel = ThemeAction::label,
            onSelected = { action ->
                when (action) {
                    ThemeAction.EDIT -> {
                        previewContours = contours
                        previewEffect = effect
                        previewRole = dynamicRole
                        previewRadius = keyboardRadius(context)
                        editTarget = null
                        previewTheme = USER_THEME_PREFIX + theme.id
                    }
                    ThemeAction.DUPLICATE -> duplicateTheme(theme)
                    ThemeAction.DELETE -> deletingTheme = theme
                }
                menuTheme = null
            },
            onDismissRequest = { menuTheme = null },
        )
    }
    renaming?.let { id ->
        val target = if (id.startsWith(USER_THEME_PREFIX)) store.find(id.removePrefix(USER_THEME_PREFIX)) else null
        if (target == null) renaming = null else ProductAlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Название темы") },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { if (it.length <= UserTheme.MAX_NAME) nameDraft = it },
                    singleLine = true,
                    label = { Text("Название") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = nameDraft.isNotBlank(),
                    onClick = {
                        userThemes = store.upsert(target.copy(name = nameDraft.trim().take(UserTheme.MAX_NAME)))
                        renaming = null
                    },
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Отмена") } },
        )
    }
    deletingTheme?.let { theme ->
        ProductAlertDialog(
            onDismissRequest = { deletingTheme = null },
            title = { Text("Удалить тему?") },
            text = { Text("Вы действительно хотите удалить тему „${theme.name}“?") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTheme(theme)
                    deletingTheme = null
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { deletingTheme = null }) { Text("Отмена") } },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg)) {
        ThemeHeading("Контрастные")
        ThemeTiles(contrastThemes, mode, selectedTheme, dynamicRole, open)
    }
    previewTheme?.let { theme ->
        fun forkTheme() {
            val id = "t" + System.currentTimeMillis().toString(36)
            val forked = UserTheme(id = id, name = "${keyboardThemeName(context, theme)} копия".take(UserTheme.MAX_NAME),
                base = Appearance.baseTheme(context, theme))
            rememberCreated(id)
            userThemes = store.upsert(forked)
            save { putString("color", USER_THEME_PREFIX + id) }
            previewTheme = USER_THEME_PREFIX + id
        }
        ProductModalSheet(onDismissRequest = ::cancelSheet) {
            // The window keeps the height it opened with: the panel that appears below is reached by
            // scrolling, so nothing jumps while blocks are being picked.
            var sheetHeight by remember(theme) { mutableStateOf(0) }
            val density = LocalDensity.current
            Column(
                Modifier.fillMaxWidth()
                    .then(if (sheetHeight > 0) Modifier.height(with(density) { sheetHeight.toDp() }) else Modifier)
                    .onSizeChanged { if (sheetHeight == 0) sheetHeight = it.height }
                    .verticalScroll(rememberScrollState())
                    .padding(start = ProductTokens.Spacing.Section, end = ProductTokens.Spacing.Section,
                        bottom = ProductTokens.Spacing.Screen),
                verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Xl),
            ) {
                val stored = if (theme.startsWith(USER_THEME_PREFIX)) store.find(theme.removePrefix(USER_THEME_PREFIX)) else null
                var draft by remember(theme) { mutableStateOf(stored) }
                // Bumped whenever a block is reset, so the panel reopens the sliders on the new values.
                var styleRevision by remember(theme) { mutableIntStateOf(0) }
                var backgroundRevision by remember(theme) { mutableIntStateOf(0) }
                var toneRevision by remember(theme) { mutableIntStateOf(0) }
                // Everything but the global recolour and the preview sits behind this, closed by default.
                var advanced by remember(theme) { mutableStateOf(false) }
                var fontDialog by remember(theme) { mutableStateOf(false) }
                val fontScope = rememberCoroutineScope()
                val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    // A font can be many megabytes: copying and parsing it on the main thread would stall
                    // the sheet, so the picker only reports what the worker found.
                    fontScope.launch {
                        val fontId = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openInputStream(uri)?.use { input -> KeyboardThemeFonts.import(context, input) }
                            }.getOrNull()
                        }
                        if (fontId != null) draft = draft?.copy(fontId = fontId)
                        else Toast.makeText(context, "Не удалось загрузить шрифт", Toast.LENGTH_SHORT).show()
                    }
                }
                val resolution = Appearance.resolveTheme(context, mode, theme, previewRole, draft)
                val palette = resolution.palette
                val baseId = draft?.base ?: Appearance.baseTheme(context, theme)
                val basePalette = Appearance.basePalette(context, mode, baseId, previewRole)
                val baseGradient = Appearance.themeGradient(context, mode, baseId, previewRole)
                val picked = editTarget
                Row(Modifier.fillMaxWidth().clickable(enabled = stored != null, role = Role.Button) {
                    nameDraft = stored?.name.orEmpty()
                    renaming = theme
                }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Sm)) {
                    Text(keyboardThemeName(context, theme), style = MaterialTheme.typography.titleLarge)
                    if (stored != null) {
                        Icon(painterResource(R.drawable.ic_clipboard_edit), "Переименовать тему",
                            Modifier.size(ProductTokens.Size.TopBarActionIcon),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                KeyboardThemePreview(theme, mode, previewContours, previewRadius, birdOnLeft, previewEffect,
                    previewRole, draft ?: Appearance.userTheme(context, theme),
                    editing = draft != null,
                    onTarget = { groups, key -> editTarget = ThemeTarget(groups, key) })
                // Plates, recording glow, font and corners. The radius edits the picked block while one
                // is picked, so a value set for the Space never leaks to the next block.
                // Pill keys (Enter, «АБВ») draw a full-height radius, so the slider must show that,
                // not the keyboard-wide value, or a rounded key would claim to be 6 dp.
                val pillPicked = picked?.key in setOf("↵", "АБВ") || picked?.groups?.contains(KeyGroup.ENTER) == true
                val fallbackRadius = if (pillPicked) pillRadius(context) else previewRadius
                val radiusValue = picked?.let { draft?.overrides?.radiusOf(it) } ?: fallbackRadius
                val fontRow = draft != null
                val fontLabel = KeyboardThemeFonts.preset(draft?.fontId)?.title
                    ?: if (draft?.fontId == null) "Системный" else "Свой шрифт"
                SettingsCells(if (fontRow) 4 else 3, "Форма и эффекты") { row ->
                    when {
                        row == 0 -> SettingsSwitchRow("Контуры клавиш", checked = previewContours,
                            onCheckedChange = { previewContours = it })
                        row == 1 -> SettingsSliderRow(
                            title = "Эффект при записи",
                            valueText = previewEffect.label,
                            value = previewEffect.ordinal.toFloat(),
                            range = 0f..RecordingEffect.entries.lastIndex.toFloat(),
                            steps = RecordingEffect.entries.size - 2,
                            onValueChange = { previewEffect = RecordingEffect.entries[it.roundToInt()] },
                        )
                        // The font only exists in a user theme, so it follows the draft.
                        fontRow && row == 2 -> FontRow(fontLabel) { fontDialog = true }
                        else -> SettingsSliderRow(
                            title = "Скругление углов",
                            valueText = "${radiusValue.roundToInt()} dp",
                            value = radiusValue,
                            range = 0f..KeyboardThemeStore.MAX_RADIUS_DP,
                            steps = KeyboardThemeStore.MAX_RADIUS_DP.roundToInt() - 1,
                        ) { value ->
                            // The track moves in whole dp, so a stored radius is a whole number too.
                            val next = value.roundToInt().toFloat()
                            val current = draft
                            if (picked != null && current != null) {
                                draft = current.copy(overrides = current.overrides.withRadius(picked, next))
                            } else previewRadius = next
                        }
                    }
                }
                if (baseUsesDynamicColor(baseId)) DynamicColorSection(mode, previewRole) { previewRole = it }
                // The one control shown by default: a global shift for every base palette colour.
                draft?.let { current ->
                    ThemeToneSection(
                        baseBackground = basePalette.background,
                        tone = current.tone,
                        resetKey = Triple(baseId, basePalette.background, toneRevision),
                    ) { tone ->
                        if (tone == null) toneRevision++
                        draft = draft?.copy(tone = tone)
                    }
                }
                if (draft == null) {
                    Text("Изменение встроенной темы сохранится как своя тема.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = { forkTheme() },
                        // The stored limit is shared with «Создать тему», so this path stops at it too.
                        enabled = userThemes.size < UserTheme.MAX_THEMES,
                        modifier = Modifier.padding(start = ProductTokens.Settings.RowInset),
                    ) { Text("Создать свою копию") }
                }
                SettingsSection {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = ProductTokens.Settings.Row)
                            .clickable(role = Role.Button) { advanced = !advanced }
                            .padding(horizontal = ProductTokens.Settings.RowInset, vertical = ProductTokens.Spacing.Xl),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Дополнительно", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Icon(
                            if (advanced) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight,
                            contentDescription = if (advanced) "Свернуть" else "Развернуть",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (advanced) {
                    draft?.let { current ->
                        val tonedBaseBackground = current.tone?.applyTo(basePalette.background) ?: basePalette.background
                        ThemeBackgroundSection(
                            background = current.background,
                            reference = tonedBaseBackground,
                            resetKey = Triple(baseId, current.tone, backgroundRevision),
                            onChange = { color ->
                                if (color == null) backgroundRevision++
                                draft = draft?.copy(background = color)
                            },
                        )
                        ThemeGradientEditor(
                            gradient = current.gradient ?: ThemeGradient(),
                            enabled = resolution.gradient != null,
                            startColor = palette.background,
                            endColor = resolution.gradient?.end ?: palette.background,
                            resetKey = Triple(baseId, current.tone, current.background),
                            onEnabledChange = { on ->
                                draft?.let { latest ->
                                    draft = if (on) {
                                        var next = latest.copy(suppressGradient = false)
                                        if (next.gradient == null && baseGradient == null) next = next.copy(gradient = ThemeGradient())
                                        next
                                    } else latest.copy(suppressGradient = true)
                                }
                            },
                            onChange = { updated -> draft = draft?.copy(gradient = updated, suppressGradient = false) },
                        )
                        if (picked != null && (picked.key != null || picked.groups.isNotEmpty())) {
                            ThemeStylePanel(
                                target = picked,
                                overrides = draft?.overrides ?: ThemeOverrides.EMPTY,
                                palette = palette,
                                revision = styleRevision,
                            ) { overrides -> draft = draft?.copy(overrides = overrides) }
                        } else {
                            SettingsSection("Клавиши") {
                                Text("Коснитесь блока или клавиши на предпросмотре, чтобы изменить её цвет и форму.",
                                    modifier = Modifier.padding(horizontal = ProductTokens.Settings.RowInset,
                                        vertical = ProductTokens.Spacing.Lg),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (fontDialog && draft != null) {
                    FontDialog(fontId = draft?.fontId,
                        onPick = { fontId ->
                            draft = draft?.copy(fontId = fontId)
                            fontDialog = false
                        },
                        onImport = {
                            fontDialog = false
                            fontPicker.launch(FONT_TYPES)
                        },
                        onDismiss = { fontDialog = false })
                }
                // Three equal buttons: leave, drop the block's own style, keep the theme.
                val resetLabel = if (picked?.key != null) "Сбросить" else "Сбросить блок"
                val canReset = picked != null && draft?.overrides?.hasOwn(picked) == true
                // 6 dp: «Сбросить блок» still fits its third of a 360 dp sheet.
                val buttonPadding = PaddingValues(horizontal = 6.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = ::cancelSheet, contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = ProductTokens.Settings.Action)) {
                        Text("Отмена", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val current = draft
                            if (current != null && picked != null) {
                                draft = current.copy(overrides = current.overrides.cleared(picked))
                                styleRevision++
                                refreshKeyboard()
                            }
                        },
                        enabled = canReset,
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = ProductTokens.Settings.Action),
                    ) { Text(resetLabel, maxLines = 1) }
                    Button(
                        onClick = {
                            draft?.let { userThemes = store.upsert(it) }
                            createdId = null
                            save {
                                putString("color", theme)
                                putBoolean("borders", previewContours)
                                putFloat("radius", previewRadius)
                                putString(DYNAMIC_COLOR_ROLE, previewRole.key)
                                setRecordingEffect(previewEffect)
                            }
                            refreshKeyboard()
                            closeSheet()
                        },
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = ProductTokens.Settings.Action),
                    ) { Text("Сохранить", maxLines = 1) }
                }
            }
        }
    }
}

private enum class ThemeAction(val label: String) {
    EDIT("Изменить"), DUPLICATE("Дублировать"), DELETE("Удалить"),
}

/**
 * The three system accent families, folded under one row: the label opens the circles, which show
 * the real colours in the current mode and a selected border.
 */
@Composable
private fun DynamicColorSection(mode: String, current: DynamicColorRole, onSelect: (DynamicColorRole) -> Unit) {
    val context = LocalContext.current
    val dark = Appearance.isDark(context, mode)
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = ProductTokens.Settings.Row)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = ProductTokens.Spacing.Lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Динамический цвет",
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(if (expanded) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight,
                contentDescription = if (expanded) "Свернуть" else "Развернуть",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) SettingsSection {
            Row(
                Modifier.fillMaxWidth().padding(start = ProductTokens.Settings.RowInset,
                    end = ProductTokens.Settings.RowInset, top = ProductTokens.Spacing.Xl,
                    bottom = ProductTokens.Spacing.Xl),
                horizontalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Lg),
            ) {
                DynamicColorRole.entries.forEach { role ->
                    val picked = role == current
                    Column(
                        Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                            .selectable(selected = picked, role = Role.RadioButton) { onSelect(role) }
                            .semantics { contentDescription = role.label; selected = picked }
                            .padding(vertical = ProductTokens.Spacing.Sm),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Md),
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape)
                                .background(Color(Appearance.dynamicAccent(context, role, dark)))
                                .border(if (picked) 2.dp else 1.dp,
                                    if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked) Icon(PhosphorIcons.Regular.Check, null, Modifier.size(16.dp),
                                tint = Color(Appearance.dynamicOnAccent(context, role)))
                        }
                        Text(role.label, style = MaterialTheme.typography.labelMedium,
                            color = if (picked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** A settings row in the shape of a slider: name on the left, the current font and a chevron on the right. */
@Composable
private fun FontRow(value: String, onClick: () -> Unit) {
    // Same box as the switch and the sliders around it: equal padding above and below.
    Row(
        Modifier.fillMaxWidth().heightIn(min = ProductTokens.Settings.Row)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ProductTokens.Settings.RowInset, vertical = ProductTokens.Spacing.Xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Шрифт клавиш", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(ProductTokens.Spacing.Md))
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(ProductTokens.Spacing.Xs))
        Icon(PhosphorIcons.Regular.CaretRight, null, Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The font of a user theme in a centred dialog: a plain list scrolls, so all the bundled faces fit
 * and nothing sticks out of the sheet the way a drop-down anchored to a row does.
 */
@Composable
private fun FontDialog(fontId: String?, onPick: (String?) -> Unit, onImport: () -> Unit, onDismiss: () -> Unit) {
    ProductAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Шрифт клавиш") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                FontDialogItem("Системный", fontId == null) { onPick(null) }
                KeyboardThemeFonts.PRESETS.forEach { font ->
                    FontDialogItem(font.title, fontId == font.id) { onPick(font.id) }
                }
                HorizontalDivider(Modifier.padding(vertical = ProductTokens.Spacing.Xxs))
                FontDialogItem("Загрузить свой шрифт…", false, onClick = onImport)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun FontDialogItem(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ProductTokens.Spacing.Md, vertical = ProductTokens.Spacing.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (selected) Icon(PhosphorIcons.Regular.Check, "Выбран", Modifier.size(18.dp))
    }
}

/** The + tile keeps the size and the styling of a wide theme tile, so it reads as part of the list. */
@Composable
private fun ThemeCreateTile(create: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Row(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .clickable(role = Role.Button) { create() }.padding(7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(66.dp).aspectRatio(1.5f).clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_keyboard_add), null, Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Создать тему", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ThemeHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun ThemeTiles(themes: List<String>, mode: String, selectedTheme: String, dynamicRole: DynamicColorRole,
    open: (String) -> Unit, onLongPress: ((String) -> Unit)? = null) {
    themes.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { id ->
                ThemeTile(id, mode, selectedTheme, Modifier.weight(1f), wide = false, open = open,
                    dynamicRole = dynamicRole, onLongPress = onLongPress?.let { press -> { press(id) } })
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeTile(id: String, mode: String, selectedTheme: String, modifier: Modifier, wide: Boolean,
    open: (String) -> Unit, dynamicRole: DynamicColorRole, onLongPress: (() -> Unit)? = null) {
    val context = LocalContext.current
    val resolution = Appearance.resolveTheme(context, mode, id, dynamicRole)
    val palette = resolution.palette
    // A theme of the user draws its own colours, so the miniature is the theme and not its base.
    val overrides = Appearance.userTheme(context, id)?.overrides
    val active = selectedTheme == id
    val shape = if (wide) MaterialTheme.shapes.large else MaterialTheme.shapes.medium
    val tappable = modifier.clip(shape).semantics { selected = active }
        .combinedClickable(role = Role.Button, onClick = { open(id) }, onLongClick = onLongPress)
    val name = keyboardThemeName(context, id)
    if (wide) {
        Row(tappable.background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ThemeSwatch(resolution, overrides, active, Modifier.width(66.dp).aspectRatio(1.5f))
            Text(name, style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        Column(tappable) {
            ThemeSwatch(resolution, overrides, active, Modifier.fillMaxWidth().aspectRatio(1.5f))
            Text(name, Modifier.padding(start = 2.dp, top = 5.dp, bottom = 3.dp),
                style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ThemeSwatch(resolution: ResolvedTheme, overrides: ThemeOverrides?, active: Boolean, modifier: Modifier) {
    val palette = resolution.palette
    val shape = MaterialTheme.shapes.medium
    val colors = MaterialTheme.colorScheme
    // The bars go through the very resolver the keyboard draws with, so an edited theme looks edited.
    val style = overrides ?: ThemeOverrides.EMPTY
    val letters = style.background("а", palette.key)
    val special = style.background(",", palette.special)
    val accent = style.background("↵", palette.accent)
    Box(modifier.background(themeBrush(resolution), shape)
        .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)) {
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(4) {
                    Box(Modifier.weight(1f).height(5.dp).background(Color(letters), CircleShape))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(3f).height(6.dp).background(Color(special), CircleShape))
                Box(Modifier.weight(1f).height(6.dp).background(Color(accent), CircleShape))
            }
        }
        if (active) {
            Surface(Modifier.align(Alignment.TopEnd).padding(4.dp).size(17.dp), shape = CircleShape,
                color = colors.primary, contentColor = colors.onPrimary) {
                Icon(painterResource(R.drawable.ic_done), null, Modifier.padding(3.dp))
            }
        }
    }
}

private class ThemeGradientBrush(private val gradient: ResolvedGradient) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val width = size.width
        val height = size.height
        val colors = listOf(Color(gradient.start), Color(gradient.end))
        return when (gradient.kind) {
            GradientKind.LINEAR -> {
                val line = linearGradientPoints(gradient.angle, width, height)
                LinearGradientShader(Offset(line[0], line[1]), Offset(line[2], line[3]), colors)
            }
            GradientKind.RADIAL -> RadialGradientShader(
                Offset(gradient.centerX.coerceIn(0f, 1f) * width, gradient.centerY.coerceIn(0f, 1f) * height),
                radialGradientRadius(gradient.centerX, gradient.centerY, width, height).coerceAtLeast(0.0001f),
                colors,
            )
        }
    }

    override fun equals(other: Any?) = other is ThemeGradientBrush && other.gradient == gradient
    override fun hashCode() = gradient.hashCode()
}

/** Same geometry as [KeyboardGradientDrawable], usable at any composable size. */
internal fun themeBrush(resolution: ResolvedTheme): Brush {
    val gradient = resolution.gradient ?: return SolidColor(Color(resolution.palette.background))
    return ThemeGradientBrush(gradient)
}

@Composable
private fun KeyboardThemePreview(id: String, mode: String, contours: Boolean, radius: Float, birdOnLeft: Boolean,
    effect: RecordingEffect, dynamicRole: DynamicColorRole,
    theme: UserTheme? = null, editing: Boolean = false,
    onTarget: ((Set<KeyGroup>, String?) -> Unit)? = null) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val dark = mode == "dark" || mode != "light" && systemDark
    val alternateMode = if (dark) "light" else "dark"
    var comparing by remember(id, mode, dark) { mutableStateOf(false) }
    val shownDark = dark != comparing
    val resolution = Appearance.resolveTheme(context, if (comparing) alternateMode else mode, id, dynamicRole, theme)
    val palette = resolution.palette
    val accent = recordingAccent(theme?.overrides, palette)
    val previewLayout = Appearance.prefs(context).savedKeyboardLayout()
    val description = if (previewLayout.russian) "Предпросмотр русской раскладки" else "Предпросмотр английской раскладки"
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ProductTokens.Spacing.Sm),
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = { comparing = !comparing },
            modifier = Modifier.semantics {
                stateDescription = if (shownDark) "Ночной предпросмотр" else "Дневной предпросмотр"
            },
        ) {
            Text(if (shownDark) "Показать день" else "Показать ночь")
        }
    }
    Column(Modifier.fillMaxWidth().clip(shape).background(themeBrush(resolution))
        .semantics { contentDescription = description }) {
        ThemeRecordingPreview(resolution, accent, contours, birdOnLeft, effect)
        AndroidView(
            factory = {
                KeyboardSurface(it, action = {}, swipe = {}, cursor = {}, startDeleteRepeat = { null }).apply {
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    keyboardLayout = previewLayout
                    // The preview's own palette from the first frame, not the active theme's gray.
                    setThemePreview(palette, contours, radius, theme)
                    this.onEditTarget = onTarget
                    editingEnabled = editing
                }
            },
            modifier = Modifier.fillMaxWidth(),
            update = { keyboard ->
                keyboard.setThemePreview(palette, contours, radius, theme)
                keyboard.onEditTarget = onTarget
                keyboard.editingEnabled = editing
            },
        )
    }
}

@Composable
private fun ThemeRecordingPreview(resolution: ResolvedTheme, accent: Int, contours: Boolean, birdOnLeft: Boolean,
    effect: RecordingEffect) {
    val context = LocalContext.current
    val palette = resolution.palette
    val bird = remember(context) { (context.applicationContext as EmbeddedVoiceProvider).createBird(context) }
    val tint = keyboardToolbarTint(palette, contours)
    val surface = keyboardRecordingSurface(palette.background, resolution.gradient?.end, palette.text, tint)
    var replay by remember(palette) { mutableIntStateOf(0) }
    val lightAlpha = remember(palette, contours) { Animatable(1f) }
    var sampleSpeech by remember(palette, contours) { mutableStateOf(false) }
    LaunchedEffect(lightAlpha, effect, accent, replay) {
        lightAlpha.snapTo(1f)
        sampleSpeech = false
        delay(750)
        sampleSpeech = true
        delay(1_350)
        sampleSpeech = false
        delay(2_400)
        lightAlpha.animateTo(0f, tween(200))
    }
    // The hit target and the glow both use the center of the same 48 dp slot.
    val inset by rememberUpdatedState(with(LocalDensity.current) { 28.dp.toPx() })
    val onLeft by rememberUpdatedState(birdOnLeft)
    val place = { bar: KeyboardRecordingBar ->
        val center = if (onLeft) inset else bar.width - inset
        bar.setOrigin(center, center)
        bar.setLightBounds(0, bar.height, 0f)
    }
    Box(Modifier.fillMaxWidth().height(48.dp).background(Color(tint))) {
        AndroidView(
            factory = {
                KeyboardRecordingBar(it).apply {
                    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place(this) }
                }
            },
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = lightAlpha.value },
            update = { bar ->
                place(bar)
                val visible = lightAlpha.value > 0f
                val phase = if (visible) VoicePhase.LISTENING else VoicePhase.READY
                val backdrop = bar.setLight(visible && effect != RecordingEffect.OFF,
                    KeyboardRecordingLight.Style(accent, surface, palette.text, palette.muted, effect))
                bar.setSpeechActive(sampleSpeech)
                bar.setSpeechLevel(if (sampleSpeech) .9f else 0f)
                bar.render(phase)
                bird.render(phase, palette.muted, backdrop, accent.takeIf { effect != RecordingEffect.OFF })
            },
        )
        Icon(painterResource(if (lightAlpha.value > 0f) R.drawable.ic_dictation_cancel else R.drawable.ic_keyboard_commands), null,
            Modifier.align(if (birdOnLeft) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 16.dp).size(20.dp),
            tint = Color(palette.muted))
        IconButton(
            onClick = { replay++ },
            modifier = Modifier.align(if (birdOnLeft) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 4.dp).size(48.dp).semantics {
                    contentDescription = "Показать индикацию записи"
                },
        ) {
            AndroidView(factory = { bird.view }, modifier = Modifier.size(38.dp))
        }
    }
}
