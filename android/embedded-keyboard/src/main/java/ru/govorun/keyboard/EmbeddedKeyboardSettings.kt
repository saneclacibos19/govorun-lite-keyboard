// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.BookOpenText
import com.adamglin.phosphoricons.regular.HandSwipeLeft
import com.adamglin.phosphoricons.regular.Keyboard
import com.adamglin.phosphoricons.regular.Microphone
import com.adamglin.phosphoricons.regular.Palette
import com.adamglin.phosphoricons.regular.SpeakerHigh
import com.adamglin.phosphoricons.regular.ShieldCheck
import com.adamglin.phosphoricons.regular.SquaresFour
import com.adamglin.phosphoricons.regular.TextAa
import com.product.ui.FeedSectionHeader
import com.product.ui.ProductChoiceSheet
import com.product.ui.ProductDivider
import com.product.ui.ProductSettingsScaffold
import com.product.ui.ProductTokens
import com.product.ui.SettingsDestination
import com.product.ui.SettingsDestinationList
import com.product.ui.SettingsLinkRow
import com.product.ui.SettingsSection
import com.product.ui.SettingsSliderRow
import com.product.ui.SettingsSwitchRow
import com.product.ui.productSettingsPadding
import kotlin.math.roundToInt
import ru.govorun.keyboard.suggestions.KEY_AUTO_CORRECT
import ru.govorun.keyboard.ui.*

/** What the bottom-row language key can do, in the order the setting shows it. */
private val utilityKeyModes = listOf(LanguageKeyMode.DEFAULT, LanguageKeyMode.EMOJI, LanguageKeyMode.SYMBOL, LanguageKeyMode.OFF)
private val utilityKeyLabels = listOf("Язык", "Эмодзи", "Свой символ", "Скрыть")

private fun languageKeySummary(mode: LanguageKeyMode, symbol: String?, holdEmoji: Boolean, holdLanguage: Boolean): String {
    val hold = when {
        holdEmoji && holdLanguage -> "эмодзи и язык"
        holdEmoji -> "эмодзи"
        holdLanguage -> "язык"
        else -> "ничего"
    }
    return when (mode) {
        LanguageKeyMode.DEFAULT -> "Язык"
        LanguageKeyMode.EMOJI -> "Эмодзи · язык по удержанию пробела"
        LanguageKeyMode.SYMBOL -> "Символ «${symbol ?: "@"}» · удержание запятой: $hold"
        LanguageKeyMode.OFF -> "Скрыта · удержание запятой: $hold"
    }
}

class SetupActivity : ComponentActivity() {
    private enum class Section(val title: String, val icon: ImageVector, val summary: String? = null) {
        APPEARANCE("Внешний вид", PhosphorIcons.Regular.Palette, "Тема, высота и шрифт"),
        THEME("Тема", PhosphorIcons.Regular.Palette),
        SOUND("Звук и вибрация", PhosphorIcons.Regular.SpeakerHigh),
        KEYS("Клавиши и эмодзи", PhosphorIcons.Regular.Keyboard),
        INPUT("Набор текста", PhosphorIcons.Regular.TextAa, "Автоисправление, подсказки и улучшение текста"),
        GESTURES("Жесты", PhosphorIcons.Regular.HandSwipeLeft, "Набор свайпом, курсор и голосовая панель"),
        TOOLBAR("Панель клавиатуры", PhosphorIcons.Regular.SquaresFour, "Инструменты, поиск, плавающий режим"),
        SECURITY("Безопасность", PhosphorIcons.Regular.ShieldCheck, "Экран и история"),
        PERSONAL("Персонализация", PhosphorIcons.Regular.BookOpenText, "Личные подсказки клавиатуры и автозаполнение"),
        BLOCKED_WORDS("Скрытые подсказки", PhosphorIcons.Regular.BookOpenText),
    }

    private data class Options(val mode: String, val color: String, val numbers: Boolean, val borders: Boolean,
        val vibration: Boolean, val vibrationStrength: KeyboardVibrationStrength,
        val dictationVibration: Boolean, val vibrationBlock: KeyboardVibrationBlock?,
        val learning: Boolean, val wordSwipe: Boolean, val trail: TrailStyle,
        val height: Int, val font: Int, val weight: Int, val cursor: Boolean, val gestureDelete: Boolean, val gestureDeleteAcceleration: Boolean, val autoCaps: Boolean,
        val doubleSpacePeriod: Boolean, val longPressDigits: Boolean, val digitHints: Boolean, val symbolHints: Boolean, val sound: Boolean,
        val suggestions: Boolean, val typedSuggestions: Boolean, val templateSuggestions: Boolean, val autoCorrect: Boolean,
        val profanity: Boolean, val effect: RecordingEffect,
        val panelGestures: Boolean, val floatingLandscape: Boolean, val inlineAutofill: Boolean,
        val languageKeyMode: LanguageKeyMode, val languageSymbol: String?, val adaptiveKeyboard: Boolean,
        val hardwareKeyboardMode: HardwareKeyboardMode, val compactInLandscape: Boolean,
        val clipboardHistory: Boolean, val autoCollapseFloating: Boolean, val symbolHoldMs: Int, val systemUserDictionary: Boolean,
        val secureBuffer: Boolean, val holdEmoji: Boolean, val holdLanguage: Boolean, val privateMode: Boolean,
        val dynamicRole: DynamicColorRole)

    private lateinit var options: MutableState<Options>
    private val provider get() = applicationContext as EmbeddedVoiceProvider
    private val prefs get() = Appearance.prefs(this)
    private var initialSection by mutableStateOf<Section?>(null)
    private var navigationRequest by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (openGeneralSettings(intent)) return
        enableEdgeToEdge()
        initialSection = requestedSection(intent)
        options = mutableStateOf(readOptions())
        setContent {
            provider.KeyboardSettingsTheme {
                settings(options.value)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openGeneralSettings(intent)) return
        navigationRequest++
        initialSection = requestedSection(intent)
        options.value = readOptions()
    }

    override fun onResume() {
        super.onResume()
        if (::options.isInitialized) options.value = readOptions()
    }

    private fun openGeneralSettings(intent: Intent): Boolean {
        if (intent.action != OPEN_SETTINGS || requestedSection(intent) != null) return false
        provider.openGovorun(this)
        finish()
        return true
    }

    private fun requestedSection(intent: Intent): Section? = when {
        intent.getBooleanExtra(EXTRA_TOOLBAR, false) -> Section.TOOLBAR
        intent.getBooleanExtra(EXTRA_PROOFREADING, false) -> Section.INPUT
        else -> null
    }

    private fun readOptions() = Options(prefs.getString("mode", "system").orEmpty(), prefs.getString("color", "dynamic").orEmpty(),
        prefs.getBoolean("numbers", false), prefs.getBoolean("borders", true), prefs.keyboardVibrationEnabled(),
        prefs.keyboardVibrationStrength(), prefs.keyboardDictationVibrationEnabled(), keyboardVibrationBlock(),
        prefs.getBoolean("learn_words", true),
        prefs.getBoolean(KeyboardPreferences.WORD_SWIPE, true),
        TrailStyle.from(prefs.getString(TrailStyle.PREF, null)),
        KeyboardPreferences.height(prefs), prefs.getInt(KeyboardPreferences.FONT, 0),
        KeyboardTypography.weight(this),
        prefs.spaceCursorEnabled(), prefs.getBoolean(KeyboardPreferences.GESTURE_DELETE, true),
        prefs.gestureDeleteAcceleration(),
        prefs.getBoolean(KeyboardPreferences.CAPITALS, true), KeyboardPreferences.doubleSpacePeriod(prefs),
        prefs.getBoolean(KeyboardPreferences.LONG_PRESS_DIGITS, true), KeyboardPreferences.digitHints(prefs), KeyboardPreferences.symbolHints(prefs),
        prefs.getBoolean(KeyboardPreferences.SOUND, false),
        prefs.getBoolean(KeyboardPreferences.SUGGESTIONS, true), prefs.getBoolean(KeyboardPreferences.TYPED_SUGGESTIONS, true),
        prefs.getBoolean(KeyboardPreferences.TEMPLATE_SUGGESTIONS, true),
        prefs.getBoolean(KEY_AUTO_CORRECT, true),
        prefs.getBoolean(KeyboardPreferences.PROFANITY, true),
        prefs.recordingEffect(),
        prefs.keyboardPanelGesturesEnabled(),
        prefs.getBoolean(FLOATING_LANDSCAPE_DOCK, true),
        prefs.getBoolean(INLINE_AUTOFILL, false),
        Appearance.languageKeyMode(this), Appearance.languageKeySymbol(this), Appearance.adaptiveKeyboard(this),
        HardwareKeyboardMode.read(prefs), prefs.getBoolean(COMPACT_IN_LANDSCAPE, true),
        prefs.getBoolean(CLIPBOARD_HISTORY, false),
        prefs.getBoolean(FLOATING_AUTO_COLLAPSE, true), KeyboardPreferences.symbolHoldMs(prefs),
        KeyboardPreferences.systemUserDictionaryEnabled(prefs),
        Appearance.secureBuffer(this),
        KeyboardPreferences.holdEmoji(prefs), KeyboardPreferences.holdLanguage(prefs), Appearance.privateFieldsRespected(this),
        Appearance.dynamicColorRole(this))
    private fun save(change: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(change).apply()
        options.value = readOptions()
    }
    @Composable
    private fun settings(values: Options) {
        var route by rememberSaveable(navigationRequest) { mutableStateOf(initialSection?.name) }
        val section = route?.let { name -> Section.entries.firstOrNull { it.name == name } }
        val goBack = {
            if (section == null || initialSection == section) finish()
            else route = when (section) {
                Section.PERSONAL -> Section.INPUT.name
                Section.THEME -> Section.APPEARANCE.name
                Section.BLOCKED_WORDS -> Section.PERSONAL.name
                else -> null
            }
        }
        var editedShortcut by remember { mutableStateOf<KeyboardStyleShortcut?>(null) }
        val sectionState = rememberSaveableStateHolder()
        var showingGestures by rememberSaveable(navigationRequest, route) { mutableStateOf(false) }
        if (showingGestures) {
            val close = { showingGestures = false }
            BackHandler(onBack = close)
            KeyboardGestureExamples(onBack = close)
            return
        }
        editedShortcut?.let { shortcut ->
            KeyboardShortcutEditorScreen(shortcut, Appearance.palette(this), onBack = { editedShortcut = null }) { next ->
                save { KeyboardEditingStyles.saveShortcut(this, next) }
                editedShortcut = null
            }
            return
        }
        sectionState.SaveableStateProvider("keyboard-settings") {
            BackHandler(onBack = goBack)
            val title = when (section) {
                Section.BLOCKED_WORDS -> stringResource(R.string.keyboard_hidden_words)
                else -> section?.title ?: "Настройки клавиатуры"
            }
            ProductSettingsScaffold(title = title, onBack = goBack) { insets ->
                if (section == Section.BLOCKED_WORDS) {
                    KeyboardBlockedWordsSettings(Modifier.fillMaxSize().padding(insets))
                } else key(section) {
                    BoxWithConstraints(Modifier.fillMaxSize().padding(insets).imePadding()) {
                        val showPreview = section == Section.APPEARANCE
                        val pinPreview = showPreview && maxHeight >= 500.dp
                        val preview: @Composable () -> Unit = {
                            KeyboardAppearancePreview(values.mode, values.color, values.borders,
                                values.height, values.font, values.weight, values.dynamicRole)
                        }
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                    .padding(productSettingsPadding()),
                                verticalArrangement = Arrangement.spacedBy(ProductTokens.Settings.GroupGap),
                            ) {
                                when (section) {
                                    null -> settingsHome { route = it.name }
                                    Section.SOUND -> KeyboardSoundSettings(
                                        values.sound, values.vibration, values.vibrationStrength,
                                        values.dictationVibration, values.vibrationBlock, ::save,
                                    )
                                    Section.TOOLBAR -> toolbar(values) { editedShortcut = it }
                                    Section.SECURITY -> security(values)
                                    Section.THEME -> KeyboardThemePicker(values.mode, values.color, values.borders,
                                        values.effect, provider.keyboardControlsOnLeft, values.dynamicRole, ::save)
                                    else -> input(values, section, { showingGestures = true }) { route = it.name }
                                }
                                if (showPreview && !pinPreview) preview()
                            }
                            if (pinPreview) preview()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun settingsHome(open: (Section) -> Unit) {
        val sections = listOf(Section.APPEARANCE, Section.KEYS, Section.INPUT, Section.GESTURES, Section.TOOLBAR, Section.SOUND, Section.SECURITY)
        SettingsDestinationList(sections.map { section ->
            SettingsDestination(section.title, section.icon, section.summary) { open(section) }
        })
    }

    @Composable
    private fun sectionRow(section: Section, open: (Section) -> Unit) {
        SettingsLinkRow(section.icon, section.title, summary = section.summary, onClick = { open(section) })
    }

    @Composable
    private fun toolbar(values: Options, onEditShortcut: (KeyboardStyleShortcut) -> Unit) {
        var floatingExpanded by rememberSaveable { mutableStateOf(false) }
        KeyboardToolbarSettings(prefs, provider, onEditShortcut)
        group("Голосовая панель") {
            SettingsSwitchRow(title = stringResource(R.string.keyboard_compact_in_landscape),
                summary = stringResource(R.string.keyboard_compact_in_landscape_summary),
                checked = values.compactInLandscape, onCheckedChange = { save { putBoolean(COMPACT_IN_LANDSCAPE, it) } })
            divider()
            FeedSectionHeader("Плавающая панель", expanded = floatingExpanded, onToggle = { floatingExpanded = !floatingExpanded })
            if (floatingExpanded) {
                divider()
                SettingsSwitchRow(title = "Плавающая панель в альбомном режиме",
                    summary = "Можно перемещать панель по экрану.",
                    checked = values.floatingLandscape, onCheckedChange = { enabled ->
                        save { putBoolean(FLOATING_LANDSCAPE_DOCK, enabled).remove(LANDSCAPE_DOCK_FLOATING) }
                    })
                divider()
                SettingsSwitchRow(title = "Сворачивать при бездействии",
                    summary = "Через 4 секунды вместо плавающей панели останется птичка.",
                    checked = values.autoCollapseFloating, onCheckedChange = { save { putBoolean(FLOATING_AUTO_COLLAPSE, it) } })
            }
            divider()
            row("Дополнительно о панели", "Вид клавиатуры в поиске и при диктовке кнопкой громкости") {
                provider.openKeyboardPanelSettings(this@SetupActivity)
            }
        }
    }

    @Composable
    private fun emojiSettings() {
        row("Эмодзи клавиатуры", "Категории и свои наборы") {
            startActivity(Intent(this@SetupActivity, KeyboardEmojiSettingsActivity::class.java))
        }
    }

    @Composable
    private fun input(values: Options, section: Section, openGestures: () -> Unit, open: (Section) -> Unit) {
        var choosingTrail by remember { mutableStateOf(false) }
        var choosingWeight by remember { mutableStateOf(false) }
        var choosingUtilityKey by remember { mutableStateOf(false) }
        var enteringSymbol by remember { mutableStateOf(false) }
        var symbolDraft by remember { mutableStateOf("") }
        var choosingHardwareKeyboard by remember { mutableStateOf(false) }
        var clearing by remember { mutableStateOf(false) }
        if (section == Section.APPEARANCE) {
            group("Оформление") {
                row("Тема", keyboardThemeName(this@SetupActivity, values.color)) { open(Section.THEME) }
            }
            group("Размеры и шрифт") {
                val heights = KeyboardHeight.percentages
                SettingsSliderRow(
                    title = "Высота клавиатуры",
                    valueText = "${values.height}%",
                    value = values.height.toFloat(),
                    range = heights.first.toFloat()..heights.last.toFloat(),
                    steps = (heights.last - heights.first) / KeyboardHeight.STEP - 1,
                ) { height -> save { putInt(KeyboardPreferences.HEIGHT, height.roundToInt()) } }
                divider()
                val fonts = KeyboardPreferences.fontChoices
                val manualFont = values.font.takeIf { it != 0 }?.coerceIn(KeyboardPreferences.fontPercentages)
                val shownPercent = manualFont ?: (LocalConfiguration.current.fontScale * 100f).roundToInt()
                val fontPosition = fonts.indices.minBy { kotlin.math.abs(fonts[it] - shownPercent) }
                SettingsSliderRow(
                    title = "Размер шрифта клавиш",
                    valueText = manualFont?.let { "$it%" } ?: "Как на устройстве",
                    value = fontPosition.toFloat(),
                    range = 0f..fonts.lastIndex.toFloat(),
                    steps = fonts.size - 2,
                    onValueChangeFinished = {
                        if (prefs.getInt(KeyboardPreferences.FONT, 0) == 0) {
                            save { putInt(KeyboardPreferences.FONT, fonts[fontPosition]) }
                        }
                    },
                ) { position -> save { putInt(KeyboardPreferences.FONT, fonts[position.roundToInt()]) } }
                OutlinedButton(
                    onClick = { save { remove(KeyboardPreferences.FONT) } },
                    enabled = manualFont != null,
                    modifier = Modifier.fillMaxWidth().padding(
                        start = ProductTokens.Settings.RowInset,
                        end = ProductTokens.Settings.RowInset,
                        bottom = ProductTokens.Spacing.Md,
                    ),
                ) {
                    Text("Размер текста с устройства")
                }
                divider()
                row("Толщина шрифта", KeyboardTypography.weightLabel(values.weight)) { choosingWeight = true }
            }
            group("Адаптация") {
                SettingsSwitchRow(
                    title = "Адаптивная клавиатура",
                    summary = "Клавиатура адаптируется под текущее окно ввода.",
                    checked = values.adaptiveKeyboard,
                    onCheckedChange = { enabled ->
                        save { putBoolean(ADAPTIVE_KEYBOARD, enabled) }
                        KeyboardService.instance?.refreshKeyboardSettings()
                    },
                )
            }
        }
        if (section == Section.KEYS) {
            group("Раскладка") {
                row("Клавиша «Язык» или «Эмодзи»",
                    languageKeySummary(values.languageKeyMode, values.languageSymbol, values.holdEmoji, values.holdLanguage)) {
                    choosingUtilityKey = true
                }
                divider()
                toggle("Цифровой ряд", values.numbers) { save { putBoolean("numbers", it) } }
                divider()
                toggle("Цифры долгим нажатием", values.longPressDigits) { save { putBoolean(KeyboardPreferences.LONG_PRESS_DIGITS, it) } }
                divider()
                SettingsSwitchRow(title = "Цифры на буквенных клавишах",
                    summary = if (values.longPressDigits) "Показывать цифры в углу букв верхнего ряда"
                        else "Включите «Цифры долгим нажатием»",
                    checked = values.digitHints && values.longPressDigits, enabled = values.longPressDigits,
                    onCheckedChange = { save { putBoolean(KeyboardPreferences.DIGIT_HINTS, it) } })
                divider()
                toggle("Подписи дополнительных символов", values.symbolHints,
                    summary = "Показывать знаки и дополнительные буквы в углу клавиш") {
                    save { putBoolean(KeyboardPreferences.SYMBOL_HINTS, it) }
                }
                divider()
                emojiSettings()
            }
            group("Меню удержания запятой") {
                SettingsSwitchRow(
                    title = "Значок «Эмодзи»",
                    summary = "Удержание запятой открывает меню значков. Если выключить оба, удержание ничего не делает.",
                    checked = values.holdEmoji,
                    enabled = values.languageKeyMode != LanguageKeyMode.EMOJI,
                    onCheckedChange = { save { putBoolean(KeyboardPreferences.HOLD_EMOJI, it) } },
                )
                divider()
                SettingsSwitchRow(
                    title = "Значок «Сменить язык»",
                    summary = "Второй значок того же меню.",
                    checked = values.holdLanguage,
                    enabled = values.languageKeyMode != LanguageKeyMode.EMOJI,
                    onCheckedChange = { save { putBoolean(KeyboardPreferences.HOLD_LANGUAGE, it) } },
                )
            }
            group("Поведение клавиш") {
                KeyboardHoldSetting(values.symbolHoldMs) { value ->
                    save { putInt(KeyboardPreferences.SYMBOL_HOLD_MS, value) }
                }
                divider()
                row(stringResource(R.string.hardware_keyboard_setting), stringResource(values.hardwareKeyboardMode.label)) {
                    choosingHardwareKeyboard = true
                }
            }
        }
        if (section == Section.GESTURES) {
            group("Набор слов") {
                SettingsSwitchRow(title = "Набор свайпом",
                    summary = "Ведите по буквам слова, не отрывая палец.",
                    checked = values.wordSwipe, onCheckedChange = { save { putBoolean(KeyboardPreferences.WORD_SWIPE, it) } })
                divider()
                row("След свайпа", values.trail.label) { choosingTrail = true }
            }
            group("Редактирование") {
                toggle("Курсор жестом по пробелу", values.cursor, "Задержите палец на пробеле и ведите влево или вправо.") {
                    save { putBoolean(KeyboardPreferences.CURSOR, it) }
                }
                divider()
                toggle("Удаление слов жестом влево", values.gestureDelete,
                    "Проведите влево от клавиши удаления. Чтобы отменить выделение, удерживайте палец на клавише пробел.") {
                    save { putBoolean(KeyboardPreferences.GESTURE_DELETE, it) }
                }
                if (values.gestureDelete) {
                    divider()
                    SettingsSwitchRow(title = "Ускоренное удаление жестом",
                        summary = "Чем дальше палец от центра, тем быстрее идут слова; у самой середины — по одному символу. Удержание на пробеле отменяет выделение.",
                        checked = values.gestureDeleteAcceleration,
                        onCheckedChange = { save { putBoolean(DELETE_ACCELERATION_GESTURE, it) } })
                }
            }
            group("Голосовая панель") {
                toggle("Жесты панели", values.panelGestures,
                    "Сверните клавиатуру свайпом вниз. Чтобы убрать последнюю вставку, проведите от птички к центру.") { enabled ->
                    save { putBoolean(KEYBOARD_PANEL_SWIPE, enabled).putBoolean(DELETE_DICTATION_GESTURE, enabled) }
                    KeyboardService.instance?.refreshKeyboardSettings()
                }
            }
            group("Обучение") {
                GestureExamplesLink(openGestures)
            }
        }
        if (section == Section.INPUT) {
            group("Автокоррекция") {
                toggle("Заглавная буква автоматически", values.autoCaps) { save { putBoolean(KeyboardPreferences.CAPITALS, it) } }
                divider()
                toggle("Исправлять опечатки", values.autoCorrect) { save { putBoolean(KEY_AUTO_CORRECT, it) } }
                divider()
                toggle("Точка по двойному пробелу", values.doubleSpacePeriod) { save { putBoolean(KeyboardPreferences.PERIOD, it) } }
            }
            group("Подсказки") {
                toggle("Показывать подсказки слов", values.suggestions) { save { putBoolean(KeyboardPreferences.SUGGESTIONS, it) } }
                divider()
                toggle("Подсказывать при наборе", values.typedSuggestions) { save { putBoolean(KeyboardPreferences.TYPED_SUGGESTIONS, it) } }
                divider()
                SettingsSwitchRow(
                    title = "Авто. подсказки из Закрепов",
                    summary = "После пяти набранных символов подсказывать закреплённую запись буфера обмена.",
                    checked = values.templateSuggestions,
                    onCheckedChange = { save { putBoolean(KeyboardPreferences.TEMPLATE_SUGGESTIONS, it) } },
                )
            }
            group("Дополнительно") { sectionRow(Section.PERSONAL, open) }
        }
        if (section == Section.PERSONAL) {
            group("Личный словарь Android") {
                toggle("Использовать в клавиатуре", values.systemUserDictionary,
                    summary = "Слова и сокращения из системного словаря в подсказках клавиатуры") {
                    save { putBoolean(KeyboardPreferences.SYSTEM_USER_DICTIONARY, it) }
                }
                divider()
                row("Открыть личный словарь Android") {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_USER_DICTIONARY_SETTINGS))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this, "Личный словарь недоступен на этом устройстве", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            group("Личные подсказки клавиатуры") {
                toggle("Фильтр нецензурных слов", values.profanity) { save { putBoolean(KeyboardPreferences.PROFANITY, it) } }
                divider()
                SettingsSwitchRow(
                    title = "Запоминать исправления и продолжения",
                    summary = "Выученные слова и продолжения зашифрованы и хранятся только на этом телефоне. Серверы Говоруна их не получают.",
                    checked = values.learning,
                    onCheckedChange = { save { putBoolean("learn_words", it) } },
                )
                divider()
                row("Очистить личные подсказки") { clearing = true }
                divider()
                row(stringResource(R.string.keyboard_hidden_words)) { open(Section.BLOCKED_WORDS) }
            }
            group("Автозаполнение") {
                SettingsSwitchRow(title = "Подсказки над клавишами",
                    summary = "Показывать варианты от службы автозаполнения Android на клавиатуре.",
                    checked = values.inlineAutofill, onCheckedChange = { save { putBoolean(INLINE_AUTOFILL, it) } })
            }
        }
        if (choosingTrail) choices("След свайпа", TrailStyle.entries.map { it.label }, values.trail.ordinal,
            onDismiss = { choosingTrail = false }) { save { putString(TrailStyle.PREF, TrailStyle.entries[it].name) } }
        if (choosingUtilityKey) choices("Клавиша в нижнем ряду", utilityKeyLabels,
            utilityKeyModes.indexOf(values.languageKeyMode),
            onDismiss = { choosingUtilityKey = false }) { index ->
            val mode = utilityKeyModes[index]
            when (mode) {
                LanguageKeyMode.SYMBOL -> {
                    symbolDraft = values.languageSymbol ?: "@"
                    enteringSymbol = true
                }
                else -> save { putString(LANGUAGE_KEY_MODE, mode.name) }
            }
        }
        if (enteringSymbol) AlertDialog(
            onDismissRequest = { enteringSymbol = false },
            title = { Text("Символ клавиши") },
            text = {
                OutlinedTextField(
                    value = symbolDraft,
                    onValueChange = { if (it.length <= UserTheme.MAX_SYMBOL) symbolDraft = it },
                    singleLine = true,
                    label = { Text("Символ") },
                )
            },
            confirmButton = {
                TextButton(enabled = symbolDraft.isNotBlank(), onClick = {
                    save {
                        putString(LANGUAGE_KEY_MODE, LanguageKeyMode.SYMBOL.name)
                        putString(LANGUAGE_KEY_SYMBOL, symbolDraft.trim().take(UserTheme.MAX_SYMBOL))
                    }
                    enteringSymbol = false
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { enteringSymbol = false }) { Text("Отмена") } },
        )
        if (choosingHardwareKeyboard) choices(
            stringResource(R.string.hardware_keyboard_setting),
            HardwareKeyboardMode.entries.map { stringResource(it.label) },
            values.hardwareKeyboardMode.ordinal,
            onDismiss = { choosingHardwareKeyboard = false },
        ) { save { putString(HardwareKeyboardMode.PREF, HardwareKeyboardMode.entries[it].name) } }
        if (choosingWeight) choices("Толщина шрифта", KeyboardTypography.weights.map(KeyboardTypography::weightLabel),
            KeyboardTypography.weights.indexOf(values.weight), onDismiss = { choosingWeight = false }) {
            save { putInt(KeyboardTypography.WEIGHT, KeyboardTypography.weights[it]) }
        }
        if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("Очистить личные подсказки?") },
            text = { Text("Клавиатура забудет запомненные слова и продолжения.") },
            confirmButton = { TextButton(onClick = {
                clearing = false
                PersonalDictionary.clear(this) { success ->
                    Toast.makeText(this, if (success) "Личные подсказки очищены" else "Не удалось очистить личные подсказки", Toast.LENGTH_SHORT).show()
                }
            }) { Text("Очистить") } }, dismissButton = { TextButton(onClick = { clearing = false }) { Text("Отмена") } })
    }
    @Composable
    private fun security(values: Options) {
        group("Экран") {
            SettingsSwitchRow(
                title = "Защита от скриншотов",
                summary = "Пока открыт буфер обмена, скриншоты и запись экрана показывают пустое место. Остальной экран не затрагивается.",
                checked = values.secureBuffer,
                onCheckedChange = { save { putBoolean(SECURE_BUFFER, it) } },
            )
        }
        group("Хранение") {
            SettingsSwitchRow(
                title = stringResource(R.string.keyboard_history_setting),
                summary = stringResource(R.string.keyboard_history_summary),
                checked = values.clipboardHistory,
                onCheckedChange = { save { putBoolean(CLIPBOARD_HISTORY, it) } },
            )
        }
        group("Приватные поля") {
            SettingsSwitchRow(
                title = "Приватный режим",
                summary = "В приватных полях и приватных вкладках не предлагает Закрепы и не сохраняет надиктованное " +
                    "в «Голосовые». Выключено — клавиатура ведёт себя как раньше.",
                checked = values.privateMode,
                onCheckedChange = { save { putBoolean(PRIVATE_MODE, it) } },
            )
        }
        group("Что защищено") {
            row("Недавние", "Только в памяти процесса, до часа: на диск не попадают никогда") {}
            row("Закрепы и голосовые", "Файлы в приватном каталоге, AES/GCM, ключ в Android Keystore") {}
        }
    }

    @Composable
    private fun group(title: String, content: @Composable () -> Unit) = SettingsSection(title, content)

    @Composable
    private fun divider() = ProductDivider()

    @Composable
    private fun row(title: String, summary: String? = null, action: () -> Unit) {
        SettingsLinkRow(title = title, summary = summary, onClick = action)
    }

    @Composable
    private fun toggle(title: String, checked: Boolean, summary: String? = null, change: (Boolean) -> Unit) {
        SettingsSwitchRow(title = title, summary = summary, checked = checked, onCheckedChange = change)
    }
    @Composable
    private fun choices(title: String, items: List<String>, selected: Int, onDismiss: () -> Unit, choose: (Int) -> Unit) {
        ProductChoiceSheet(
            title = title,
            selected = selected,
            options = items.indices.toList(),
            optionLabel = items::get,
            onSelected = choose,
            onDismissRequest = onDismiss,
        )
    }

    companion object {
        internal const val OPEN_SETTINGS = "ru.govorun.keyboard.action.OPEN_SETTINGS"
        internal const val EXTRA_TOOLBAR = "keyboard_toolbar"
        internal const val EXTRA_PROOFREADING = "keyboard_proofreading"
    }
}
