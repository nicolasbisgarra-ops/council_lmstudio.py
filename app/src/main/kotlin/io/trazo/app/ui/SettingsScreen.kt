package io.trazo.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.trazo.app.TrazoApp
import io.trazo.app.data.DEFAULT_QUICK_COLORS
import io.trazo.app.data.EraserMode
import io.trazo.app.data.label
import io.trazo.core.ImagePreset
import io.trazo.app.data.PaperTone
import io.trazo.app.data.SideButtonAction
import io.trazo.app.data.ThemeMode
import io.trazo.app.data.TrazoSettings
import io.trazo.app.data.UiStyle
import io.trazo.core.MathNotes
import io.trazo.core.Paper

/** Desde este ancho las preferencias van en dos paneles. */
private const val TWO_PANE_DP = 840

/** Qué color libre se está eligiendo en las preferencias. */
private sealed interface PrefColor {
    data object Accent : PrefColor
    data class Quick(val slot: Int) : PrefColor
    /** Uno de los dos colores que alternan dos clics del botón del lápiz. */
    data class Swap(val slot: Int) : PrefColor
    /** El color de los resultados que completa la hoja al escribir «=». */
    data object MathResult : PrefColor
}

/**
 * Lista de secciones con páginas internas; volver desde una página conserva la búsqueda.
 * @param initialSection abre directo esa página (desde el editor); volver desde ella cierra las preferencias.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, initialSection: String? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as TrazoApp
    val store = app.settings
    var lastCrashReport by remember(app) { mutableStateOf(app.crashReports.readLatest()) }
    // Los informes guardados antes de instalar la versión actual no sirven para diagnosticarla.
    val installedAt = remember(app) {
        @Suppress("DEPRECATION")
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrNull()
    }
    val s by store.settings.collectAsState()
    val stylus = remember { hasStylusDevice() }
    var picking by remember { mutableStateOf<PrefColor?>(null) }
    var page by rememberSaveable { mutableStateOf(initialSection) }
    var query by rememberSaveable { mutableStateOf("") }
    var resetTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val section = PreferenceSection.entries.firstOrNull { it.name == page }
    // Tablet: secciones a la izquierda y contenido a la derecha; teléfono: lista y página.
    val wide = LocalConfiguration.current.screenWidthDp >= TWO_PANE_DP
    val shown = section ?: PreferenceSection.APPEARANCE.takeIf { wide }
    val focusManager = LocalFocusManager.current
    val update = store::update
    val openSection: (PreferenceSection) -> Unit = { target ->
        focusManager.clearFocus()
        picking = null
        page = target.name
    }
    val back: () -> Unit = {
        if (wide || section == null || page == initialSection) onBack() else { page = null; picking = null }
    }
    BackHandler(enabled = !wide && section != null) { back() }
    val listScroll = rememberScrollState()

    val footer: @Composable () -> Unit = {
        Text(
            "Todo funciona sin conexión, salvo el Modo IA cuando lo usás y la sincronización con tus dispositivos (solo en la red de casa o Tailscale). Los cuadernos se guardan como trazos editables en este dispositivo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        )
    }
    val reset: @Composable (PreferenceSection?, Modifier) -> Unit = { target, modifier ->
        StyledButton(onClick = { resetTarget = target?.name ?: "ALL" }, modifier = modifier, kind = ButtonKind.OUTLINED) {
            Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (target == null) "Restablecer preferencias" else "Volver a fábrica")
        }
    }
    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.verticalScroll(listScroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 8.dp else 12.dp)) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("Buscar ajustes") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (query.isBlank()) {
                PreferenceSection.entries.forEach { item ->
                    PreferenceLink(item.icon(), item.title, item.summary, item.iconTint(), selected = wide && item == shown) { openSection(item) }
                }
            } else {
                val search = query.preferenceSearchKey()
                val matches = PreferenceSection.entries.flatMap { item ->
                    item.settingNames.filter { name ->
                        name.preferenceSearchKey().contains(search) || item.title.preferenceSearchKey().contains(search)
                    }.map { name -> item to name }
                }
                if (matches.isEmpty()) Hint("No encontramos ajustes con ese nombre.")
                matches.forEach { (item, name) ->
                    PreferenceLink(item.icon(), name, item.title, item.iconTint()) { openSection(item) }
                }
            }

            lastCrashReport?.let { crashReport ->
                val crashAt = io.trazo.app.data.CrashReportStore.timeOf(crashReport)
                val stale = crashAt == null || (installedAt != null && crashAt < installedAt)
                Text(
                    buildString {
                        append("Último cierre: ")
                        append(
                            crashAt?.let {
                                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                    .format(java.util.Date(it))
                            } ?: "fecha desconocida",
                        )
                        if (stale) append(" · de una versión anterior, ya no aplica")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                StyledButton(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Informe de error de Trazo")
                            putExtra(Intent.EXTRA_TEXT, crashReport)
                        }
                        context.startActivity(Intent.createChooser(send, "Compartir último error"))
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    kind = ButtonKind.OUTLINED,
                ) { Text("Compartir último error") }
                StyledButton(
                    onClick = {
                        app.crashReports.clear()
                        lastCrashReport = null
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    kind = ButtonKind.TEXT,
                ) { Text("Borrar informe") }
                Text(
                    "El informe contiene datos técnicos; no incluye mensajes de error ni contenido escrito.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            reset(null, Modifier.align(Alignment.CenterHorizontally))
            if (!wide) footer()
        }
    }
    val detail: @Composable (PreferenceSection, Modifier) -> Unit = { target, modifier ->
        key(target) {
            Box(modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.readingWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SettingsPage(target, s, stylus, update) { picking = it }
                    // Los perfiles del Modo IA tienen su propio borrado, por perfil.
                    if (target != PreferenceSection.AI && target != PreferenceSection.SYNC) {
                        reset(target, Modifier.align(Alignment.CenterHorizontally))
                    }
                    footer()
                }
            }
        }
    }

    Scaffold(
        topBar = { BackBar(if (wide) "Preferencias" else section?.title ?: "Preferencias", back) },
    ) { padding ->
        // Los campos de las páginas quedan por encima del teclado.
        Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    list(Modifier.width(320.dp).fillMaxHeight())
                    VerticalDivider()
                    detail(shown!!, Modifier.weight(1f).fillMaxHeight())
                }
            } else if (shown == null) {
                list(Modifier.readingWidth().fillMaxHeight())
            } else {
                detail(shown, Modifier.fillMaxSize())
            }
        }
    }

    picking?.let { target ->
        ColorPickerDialog(
            initial = when (target) {
                PrefColor.Accent -> s.accent
                is PrefColor.Quick -> s.quickColors.getOrElse(target.slot) { s.penColor }
                is PrefColor.Swap -> s.swapColors.getOrElse(target.slot) { s.penColor }
                PrefColor.MathResult -> s.mathResultColor
            },
            title = when (target) {
                PrefColor.Accent -> "Color de acento"
                is PrefColor.Quick -> "Color rápido"
                is PrefColor.Swap -> "Color del doble clic ${target.slot + 1}"
                PrefColor.MathResult -> "Color de lo autocompletado"
            },
            onDismiss = { picking = null },
            onPick = { c ->
                picking = null
                when (target) {
                    PrefColor.Accent -> update { it.copy(accent = c) }
                    is PrefColor.Quick -> update { st -> st.copy(quickColors = st.quickColors.mapIndexed { i, q -> if (i == target.slot) c else q }) }
                    is PrefColor.Swap -> update { st -> st.copy(swapColors = st.swapColors.mapIndexed { i, q -> if (i == target.slot) c else q }) }
                    PrefColor.MathResult -> update { it.copy(mathResultColor = c) }
                }
            },
            suggestions = if (target == PrefColor.Accent) AccentPresets.map { it.accent } else PenPalette,
        )
    }

    resetTarget?.let { target ->
        val targetSection = PreferenceSection.entries.firstOrNull { it.name == target }
        AlertDialog(
            onDismissRequest = { resetTarget = null },
            title = { Text(targetSection?.let { "¿Restablecer ${it.title}?" } ?: "¿Restablecer las preferencias?") },
            text = { Text(
                if (targetSection == null) "Vuelven todas las preferencias a sus valores de fábrica. Tus cuadernos y patrones no cambian."
                else "Vuelven los valores de fábrica de ${targetSection.title}. Las otras secciones, tus cuadernos y tus patrones no cambian.",
            ) },
            confirmButton = { TextButton(onClick = {
                resetTarget = null
                update { if (targetSection == null) TrazoSettings() else it.resetSection(targetSection) }
            }) { Text("Restablecer") } },
            dismissButton = { TextButton(onClick = { resetTarget = null }) { Text("Cancelar") } },
        )
    }
}

private fun PreferenceSection.icon(): ImageVector = when (this) {
    PreferenceSection.APPEARANCE -> TrazoIcons.Palette
    PreferenceSection.PEN -> TrazoIcons.Pen
    PreferenceSection.PAPER -> TrazoIcons.Paper
    PreferenceSection.TOOLS -> TrazoIcons.Eraser
    PreferenceSection.RECOGNITION -> TrazoIcons.Wand
    PreferenceSection.MATH -> TrazoIcons.Calculate
    PreferenceSection.GENERAL -> Icons.Filled.Settings
    PreferenceSection.AI -> AiStarsIcon
    PreferenceSection.SYNC -> Icons.Filled.Refresh
}

@Composable
private fun PreferenceSection.iconTint(): Color = if (this == PreferenceSection.AI) Color.Unspecified else LocalContentColor.current

@Composable
private fun PreferenceLink(icon: ImageVector, title: String, summary: String, tint: Color, selected: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(24.dp), tint = tint)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    summary, style = MaterialTheme.typography.bodySmall,
                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsPage(
    section: PreferenceSection,
    s: TrazoSettings,
    stylus: Boolean,
    update: ((TrazoSettings) -> TrazoSettings) -> Unit,
    pick: (PrefColor) -> Unit,
) {
    when (section) {
        PreferenceSection.APPEARANCE -> PrefCard("Apariencia") {
            Text("Estilo", style = MaterialTheme.typography.bodyMedium)
            StyleGrid(s.uiStyle) { st -> update { it.copy(uiStyle = st) } }
            if (s.uiStyle == UiStyle.CLASSIC) {
                Text("Tema", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(ThemeMode.entries, s.themeMode, { it.label }, { m -> update { it.copy(themeMode = m) } })
                Text("Color de acento", style = MaterialTheme.typography.bodyMedium)
                AccentGrid(s, onPick = { p -> update { it.copy(accent = p.accent, accent2 = p.second) } }, onCustom = { pick(PrefColor.Accent) })
            } else {
                Hint("${s.uiStyle.label} trae sus propios colores, letras y hoja. Para elegir tema claro u oscuro y el color de acento, volvé a «Clásico».")
            }
            Text("Tono de hoja", style = MaterialTheme.typography.bodyMedium)
            ChoiceRow(PaperTone.entries, s.paperTone, { it.label }, { t -> update { it.copy(paperTone = t) } })
            Hint("OLED usa negro puro. En hoja oscura las tintas oscuras se ven claras; el color guardado de cada trazo no cambia.")
        }
        PreferenceSection.PEN -> {
            PrefCard("Botones del lápiz") {
                Text(
                    if (stylus) "Lápiz detectado en este dispositivo." else "No se detectó lápiz: podés habilitar el dedo para escribir en General.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Botón lateral (mantener apretado)", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(SideButtonAction.entries, s.sideButton, { it.label }, { a -> update { it.copy(sideButton = a) } })
                Hint("Con «Goma», mientras tengas apretado el botón del S Pen borrás; al soltarlo seguís con la herramienta de antes.")
                Text("Botón en el aire (sin tocar la pantalla)", style = MaterialTheme.typography.bodyMedium)
                Hint(
                    "1 clic abre la ruleta de herramientas y colores; 2 clics alternan entre estos dos colores; " +
                        "3 clics prenden o apagan el modo formas. En Galaxy, si se abre Air command, desactivá " +
                        "«Abrir Air command con el botón del lápiz» en los ajustes del S Pen.",
                )
                Text("Colores del doble clic", style = MaterialTheme.typography.bodyMedium)
                Row5(s.swapColors, onPick = { pick(PrefColor.Swap(it)) }, label = "Cambiar el color del doble clic")
            }
            PrefCard("Colores rápidos") {
                Hint("Los cinco colores de la barra del editor. Tocá uno para cambiarlo.")
                Row5(s.quickColors, onPick = { pick(PrefColor.Quick(it)) })
                StyledButton(onClick = { update { it.copy(quickColors = DEFAULT_QUICK_COLORS) } }, kind = ButtonKind.TEXT) { Text("Volver a los colores de fábrica") }
            }
        }
        PreferenceSection.PAPER -> {
            PrefCard("Cuadernos nuevos") {
                Text("Papel", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(Paper.entries, s.paper, ::paperName, { p -> update { it.copy(paper = p) } })
                Hint("Cada cuaderno puede cambiar su papel desde la barra del editor.")
            }
            PrefCard("Imágenes") {
                Hint(
                    "Ajuste que se aplica solo al pegar, arrastrar o importar una imagen. «Documento» deja fondo blanco y " +
                        "texto negro, sin sombras; «Modo oscuro» muestra el texto claro sobre la hoja oscura, sin encandilar.",
                )
                Text("En hoja clara", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(ImagePreset.entries, s.imagePresetLight, { it.label }, { m -> update { it.copy(imagePresetLight = m) } })
                Text("En hoja oscura", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(ImagePreset.entries, s.imagePresetDark, { it.label }, { m -> update { it.copy(imagePresetDark = m) } })
            }
        }
        PreferenceSection.TOOLS -> {
            PrefCard("Goma") {
                Text("Modo de la goma", style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(EraserMode.entries, s.eraserMode, { it.label }, { m -> update { it.copy(eraserMode = m) } })
                LabeledSlider(
                    "Tamaño de la goma", "${s.eraserRadiusDp.toInt()} dp", s.eraserRadiusDp, 4f..40f,
                    onChange = { v -> update { it.copy(eraserRadiusDp = v.toInt().toFloat()) } },
                )
            }
            PrefCard("Herramientas de la barra") { ToolbarPreferences(s, update) }
            PrefCard("Entradas de la ruleta") { WheelPreferences(s, update) }
        }
        PreferenceSection.RECOGNITION -> PrefCard("Reconocimiento") {
            SwitchRow(
                "Auto-alinear lo reconocido", s.autoAlign, { on -> update { it.copy(autoAlign = on) } },
                subtitle = "Lo nuevo toma la altura y la línea de la forma más cercana del renglón; un ), ] o } se iguala con su apertura. " +
                    "También se cambia con 2 dedos apoyados y un tercero tocando 2 veces.",
            )
            LabeledSlider(
                "Pausa para convertir", "${s.holdMillis} ms", s.holdMillis.toFloat(), 100f..1000f,
                onChange = { v -> update { it.copy(holdMillis = Math.round(v / 100) * 100L) } }, steps = 8,
            )
            LabeledSlider(
                "Temblor tolerado", "${"%.0f".format(s.tremorRadiusDp)} dp", s.tremorRadiusDp, 2f..16f,
                onChange = { v -> update { it.copy(tremorRadiusDp = v.toInt().toFloat()) } },
            )
            SwitchRow("Mostrar el anillo de pausa", s.showHoldIndicator, { on -> update { it.copy(showHoldIndicator = on) } })
            SwitchRow(
                "Aprender de mis correcciones", s.learnFromCorrections, { on -> update { it.copy(learnFromCorrections = on) } },
                subtitle = "Al enseñar o corregir un gesto en la hoja, se guarda como ejemplo del patrón.",
            )
        }
        PreferenceSection.MATH -> PrefCard("Cuentas en la hoja") {
            SwitchRow(
                "Resolver las cuentas", s.mathNotes, { on -> update { it.copy(mathNotes = on) } },
                subtitle = "Al terminar un renglón con = aparece el resultado con tus patrones, usando los valores " +
                    "escritos en otros renglones de la misma hoja (x = 3); cada hoja es independiente. " +
                    "Con el lazo también podés elegir «Calcular».",
            )
            Text("Color de lo autocompletado", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ColorDot(s.mathResultColor, selected = false, onClick = { pick(PrefColor.MathResult) }, size = 32.dp, description = "Cambiar el color de lo autocompletado")
                StyledButton(onClick = { update { it.copy(mathResultColor = MathNotes.DEFAULT_RESULT_COLOR) } }, kind = ButtonKind.TEXT) { Text("Volver al verde") }
            }
            Hint("Lo autocompletado no se guarda como tinta: se recalcula al cambiar la cuenta. «Calcular» con el lazo sí lo escribe en la hoja.")
        }
        PreferenceSection.AI -> AiSettingsPage()
        PreferenceSection.SYNC -> SyncSettingsPage()
        PreferenceSection.GENERAL -> PrefCard("General") {
            SwitchRow("Vibrar al reemplazar un gesto", s.haptics, { on -> update { it.copy(haptics = on) } })
            SwitchRow("Tachar para borrar", s.scratchToErase, { on -> update { it.copy(scratchToErase = on) } }, subtitle = "Un zigzag apretado encima de lo escrito lo borra (se deshace con deshacer).")
            SwitchRow(
                "Escribir también con el dedo", s.fingerDraws, { on -> update { it.copy(fingerDraws = on) } },
                subtitle = "Si está activo, el dedo deja de desplazar la hoja (usá dos dedos o la mano de la barra).",
            )
            SwitchRow(
                "Gestos con pausa del lápiz", s.gesturesEnabled, { on -> update { it.copy(gesturesEnabled = on) } },
                subtitle = "Sostené la punta quieta al terminar un gesto y se reemplaza por tu tinta. También se cambia con 3 dedos, o con 1 dedo apoyado y otro tocando 2 veces.",
            )
            DeviceLogSettings(s.deviceLog) { on -> update { it.copy(deviceLog = on) } }
        }
    }
}

@Composable
internal fun PrefCard(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title, Modifier.padding(start = 4.dp))
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Los estilos visuales como tarjetas con una muestra de sus colores. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleGrid(current: UiStyle, onPick: (UiStyle) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Columnas iguales: tantas como entren de 140 dp, sin dejar un hueco al costado.
        val fit = ((maxWidth + 10.dp) / 150.dp).toInt()
        val columns = if (fit >= UiStyle.entries.size) UiStyle.entries.size else fit.coerceIn(2, 3)
        // Medio dp menos para que el redondeo a píxeles no empuje la última columna abajo.
        val cardWidth = (maxWidth - 10.dp * (columns - 1)) / columns - 0.5.dp
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        UiStyle.entries.forEach { st ->
            val selected = st == current
            val (bg, surface, accent, text) = st.swatch
            Column(
                Modifier
                    .width(cardWidth)
                    .clip(RoundedCornerShape(14.dp))
                    .border(
                        if (selected) 3.dp else 1.dp,
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(role = Role.RadioButton, onClick = { onPick(st) })
                    .semantics {
                        contentDescription = "Estilo ${st.label}: ${st.summary}"
                        this.selected = selected
                    },
            ) {
                Box(Modifier.fillMaxWidth().height(64.dp).background(bg).padding(10.dp)) {
                    Box(Modifier.width(44.dp).height(44.dp).clip(RoundedCornerShape(minOf(st.coverRadius, 12.dp))).background(surface))
                    Box(Modifier.align(Alignment.TopEnd).width(48.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(text))
                    Box(Modifier.align(Alignment.BottomEnd).size(22.dp).clip(if (st == UiStyle.SUIZO) RoundedCornerShape(0.dp) else CircleShape).background(accent))
                    if (selected) Icon(Icons.Filled.Check, null, tint = accent, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 30.dp).size(20.dp))
                }
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(st.label, style = MaterialTheme.typography.labelLarge)
                    Text(st.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 3)
                }
            }
        }
    }
    }
}

/** Preajustes de acento (dos tonos por círculo) y el arcoíris para un acento libre. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentGrid(s: TrazoSettings, onPick: (AccentPreset) -> Unit, onCustom: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentPresets.forEach { p ->
            val selected = p.accent == s.accent && p.second == s.accent2
            Column(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.RadioButton, onClick = { onPick(p) })
                    .semantics {
                        contentDescription = "Acento ${p.name}"
                        this.selected = selected
                    }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        drawRect(Color(p.accent), size = Size(size.width / 2f, size.height))
                        drawRect(Color(p.second), topLeft = Offset(size.width / 2f, 0f), size = Size(size.width / 2f, size.height))
                    }
                    if (selected) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Text(p.name, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RainbowDot(onCustom, size = 40.dp, description = "Acento personalizado")
            Text("Otro", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Los colores rápidos, cada uno se cambia con un toque. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Row5(colors: List<Int>, onPick: (Int) -> Unit, label: String = "Cambiar el color rápido") {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        colors.forEachIndexed { i, c ->
            ColorDot(c, selected = false, onClick = { onPick(i) }, size = 32.dp, description = "$label ${i + 1}")
        }
    }
    Spacer(Modifier.height(2.dp))
}
