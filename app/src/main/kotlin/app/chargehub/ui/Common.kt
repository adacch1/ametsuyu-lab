@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.Control
import app.chargehub.DeviceUi
import app.chargehub.R
import app.chargehub.glued
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** A button at the foot of a page. One that is [risky] has the color of an error. */
class PageButton(val text: String, val enabled: Boolean = true, val risky: Boolean = false, val onClick: () -> Unit)

/** A screen with a list under a bar that stays. A screen with [onBack] opens from another one. */
@Composable
fun Screen(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** The space between the rows. Tiles need more than the rows of one group. */
    gap: Dp = ListItemDefaults.SegmentedGap,
    main: PageButton? = null,
    other: PageButton? = null,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val bar by animateColorAsState(if (list.canScrollBackward) MaterialTheme.colorScheme.surfaceContainerHigh else pageColor, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "bar")
    val aside = other?.takeIf { main != null && largeText }
    Scaffold(
        topBar = {
            Bar(bar, onBack, actions) {
                Column(Modifier.weight(1f)) {
                    FitText(title, MaterialTheme.typography.titleLarge, Modifier.semantics { heading() })
                    if (subtitle != null) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        bottomBar = { Dock(main, other) },
        containerColor = pageColor,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            Modifier.fillMaxSize(),
            list,
            PaddingValues(
                start = padding.calculateLeftPadding(direction) + 16.dp,
                end = padding.calculateRightPadding(direction) + 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + if (main == null && other == null) 24.dp else 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            content()
            if (aside != null) item { FootButton(aside, tonal = true) }
        }
    }
}

/** The height of the tabs, which float over the foot of a page. */
val LocalFoot = staticCompositionLocalOf { 0.dp }

/** The heights of the docks on the screen, so the messages of the app can stand over them. */
val LocalDocks = staticCompositionLocalOf { mutableStateMapOf<Any, Int>() }

/**
 * The buttons at the foot of a page. They stay while the page scrolls, and rise with the keyboard. The [main] one stands at the
 * right. For large text, it is alone, and the page ends with the [other] one.
 */
@Composable
private fun Dock(main: PageButton?, other: PageButton?) {
    if (main == null && other == null) return
    val docks = LocalDocks.current
    val key = remember { Any() }
    DisposableEffect(docks) { onDispose { docks -= key } }
    val ground = pageColor
    // The page fades out over the buttons.
    val fade = Modifier.drawBehind {
        val high = 16.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), -high, 0f), Offset(0f, -high), Size(size.width, high))
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { docks[key] = it.height }.then(fade).background(ground).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        if (main != null && other != null && !largeText) Pair({ FootButton(other, it, tonal = true) }, { FootButton(main, it) })
        else (main ?: other)?.let { FootButton(it, tonal = main == null) }
    }
}

@Composable
private fun FootButton(button: PageButton, modifier: Modifier = Modifier, tonal: Boolean = false) = MainButton(
    button.text, modifier, button.enabled,
    when {
        button.risky -> MaterialTheme.colorScheme.run { ButtonDefaults.buttonColors(error, onError) }
        tonal -> ButtonDefaults.filledTonalButtonColors()
        else -> ButtonDefaults.buttonColors()
    },
    button.onClick,
)

/** The bar of every screen: the way back, the [title], and the actions. */
@Composable
private fun Bar(color: Color, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit, title: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().background(color).statusBarsPadding().heightIn(min = BAR).padding(start = if (onBack == null) 20.dp else 4.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) SymbolButton(R.drawable.ic_arrow_back, "Back", onBack)
    title()
    // A menu opens at the box that holds it, so the actions need one of their own.
    Row(verticalAlignment = Alignment.CenterVertically, content = actions)
}

/**
 * A page with one big thing on top. The [header] has the color of power while something [glows], and the [content] is on a
 * sheet that slides over it. The bar stays: it shows [label] over the header, and [title] after the header is gone.
 * The [front] stands in front of both, and scrolls with them. The [sky] stands still behind the header, and the buttons [main] and [other] stay at the foot.
 */
@Composable
fun GlowPage(
    title: String,
    label: String,
    glows: Boolean,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    front: (@Composable BoxScope.() -> Unit)? = null,
    sky: @Composable BoxScope.() -> Unit = {},
    scroll: ScrollState = rememberScrollState(),
    header: @Composable ColumnScope.() -> Unit,
    main: PageButton? = null,
    other: PageButton? = null,
    /** The background and the text color of the header, if it shows a verdict. */
    tones: Pair<Color, Color>? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val tone by animateColorAsState(tones?.first ?: if (glows) Glow.fill else Glow.track, motion.slowEffectsSpec(), label = "header")
    val ink by animateColorAsState(tones?.second ?: Glow.ink, motion.slowEffectsSpec(), label = "ink")
    val docked = main != null || other != null
    val sheet: @Composable ColumnScope.() -> Unit = {
        content()
        if (main != null && other != null && largeText) FootButton(other, tonal = true)
    }
    if (lying && front == null) return LyingPage(label, tone, ink, scroll, onBack, actions, sky, header, main, other, sheet)
    val room = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + BAR
    val (top, reach) = with(LocalDensity.current) { room.roundToPx() to LAP.roundToPx() }
    var head by remember { mutableIntStateOf(0) }
    val covered by remember(reach) { derivedStateOf { head > 0 && scroll.value > head - reach } }
    Column(Modifier.fillMaxSize().background(pageColor)) {
        Box(Modifier.weight(1f)) {
            // The sky stands still, and the sheet slides over it.
            Box(Modifier.fillMaxSize().drawWithContent { clipRect(bottom = (top + head).toFloat()) { drawRect(tone); this@drawWithContent.drawContent() } }, content = sky)
            Box(Modifier.fillMaxSize().padding(top = room).clipToBounds().verticalScroll(scroll)) {
                Column {
                    CompositionLocalProvider(LocalContentColor provides ink) {
                        // The header fades while the sheet slides over it, so the bar never cuts through it.
                        Column(Modifier.fillMaxWidth().onSizeChanged { head = it.height }.graphicsLayer { alpha = (1 - 1.3f * scroll.value / (head - reach).coerceAtLeast(1)).coerceIn(0f, 1f) }, content = header)
                    }
                    Column(
                        Modifier.overlap(LAP).fillMaxWidth().background(pageColor, RoundedCornerShape(topStart = LAP, topEnd = LAP))
                            .then(if (docked) Modifier else Modifier.navigationBarsPadding()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (docked) 16.dp else LocalFoot.current + 24.dp),
                        Arrangement.spacedBy(8.dp), content = sheet,
                    )
                }
                if (front != null) Box(Modifier.matchParentSize(), content = front)
            }
            val over = Glow.track
            val bar by animateColorAsState(if (covered) over else over.copy(alpha = 0f), motion.defaultEffectsSpec(), label = "bar")
            CompositionLocalProvider(LocalContentColor provides if (covered) Glow.ink else ink) {
                Bar(bar, onBack, actions) {
                    AnimatedContent(covered, Modifier.weight(1f), { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) }, label = "title") {
                        FitText(if (it) title else label, MaterialTheme.typography.titleLarge, Modifier.fillMaxWidth().semantics { heading() })
                    }
                }
            }
        }
        Dock(main, other)
    }
}

/** Whether the phone lies on its side. It is so low then that parts stand next to each other, and not on top of each other. */
val lying @Composable get() = LocalWindowInfo.current.containerDpSize.run { height < 480.dp && width > height }

/** A [GlowPage] on a phone that lies on its side. The [header] stays, and the sheet scrolls next to it. Without [onBack], the tabs stand at its other side. */
@Composable
private fun LyingPage(
    label: String,
    tone: Color,
    ink: Color,
    scroll: ScrollState,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    sky: @Composable BoxScope.() -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    main: PageButton?,
    other: PageButton?,
    content: @Composable ColumnScope.() -> Unit,
) = Row(Modifier.fillMaxSize().clip(if (onBack == null) RoundedCornerShape(topStart = LAP, bottomStart = LAP) else RectangleShape).background(tone)) {
    val camera = WindowInsets.displayCutout
    Box(Modifier.weight(0.9f).fillMaxHeight().clipToBounds()) {
        sky()
        CompositionLocalProvider(LocalContentColor provides ink) {
            Column(Modifier.windowInsetsPadding(camera.only(WindowInsetsSides.Start))) {
                Bar(Color.Transparent, onBack, actions) { FitText(label, MaterialTheme.typography.titleLarge, Modifier.weight(1f).semantics { heading() }) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.Bottom, content = header)
            }
        }
    }
    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = LAP, bottomStart = LAP)).background(pageColor).statusBarsPadding().windowInsetsPadding(camera.only(WindowInsetsSides.End))) {
        Column(
            Modifier.weight(1f).verticalScroll(scroll).then(if (main == null && other == null) Modifier.navigationBarsPadding() else Modifier).padding(16.dp),
            Arrangement.spacedBy(8.dp), content = content,
        )
        Dock(main, other)
    }
}

private val BAR = 64.dp

/** How far the sheet reaches over the header. */
val LAP = 28.dp

private fun Modifier.overlap(by: Dp) = layout { measurable, limits ->
    val box = measurable.measure(limits)
    val up = by.roundToPx()
    layout(box.width, (box.height - up).coerceAtLeast(0)) { box.place(0, -up) }
}

/** Whether the owner reads large text. Parts that stand side by side then need a line of their own. */
val largeText @Composable get() = LocalDensity.current.fontScale > 1.4f

/** One line of text that shrinks before it gets cut. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text, modifier, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(style.fontSize * 0.55f, style.fontSize, 0.5.sp))

/** Parts of equal size next to each other, or one under the other for large text. */
@Composable
fun Pair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) =
    if (largeText) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    } else Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        first(Modifier.weight(1f).fillMaxHeight())
        second(Modifier.weight(1f).fillMaxHeight())
    }

@Composable
fun Symbol(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), description, modifier, tint)

@Composable
fun SymbolButton(@DrawableRes id: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    IconButton(onClick, shapes = IconButtonDefaults.shapes(), modifier = modifier, enabled = enabled) { Symbol(id, description) }

/** The question or the state of a step, in the header of a [GlowPage]. */
@Composable
fun Question(text: String, note: String? = null) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 52.dp), Arrangement.spacedBy(4.dp)) {
    Text(text, style = MaterialTheme.typography.displaySmall.copy(lineBreak = LineBreak.Heading))
    if (note != null) Text(note, style = MaterialTheme.typography.titleMedium)
}

/** What a page is about, in its header. The [value] is the main thing. Without one, the [title] is. An [icon] marks a problem. */
@Composable
fun Headline(title: String, value: String? = null, note: String? = null, @DrawableRes icon: Int? = null) = Column {
    val style = MaterialTheme.typography.run { if (value == null) headlineMedium else titleLarge }
    if (icon != null) Symbol(icon, null, Modifier.padding(bottom = 8.dp).size(32.dp))
    Text(title, style = style.copy(lineBreak = LineBreak.Heading), maxLines = if (value == null) 6 else 3, overflow = TextOverflow.Ellipsis)
    if (value != null) Reading(value, 60.sp, color = LocalContentColor.current, fit = true)
    if (note != null) Text(note.glued(), Modifier.padding(top = if (value == null) 4.dp else 0.dp), style = MaterialTheme.typography.titleMedium)
}

/** The header of a [GlowPage] about one product, whose [picture] stands on the edge of the sheet. */
@Composable
fun ProductHeader(title: String, value: String? = null, note: String? = null, @DrawableRes icon: Int? = null, picture: @Composable (Modifier) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = LAP), Arrangement.spacedBy(12.dp), Alignment.Bottom,
) {
    Box(Modifier.weight(1f).padding(bottom = 20.dp)) { Headline(title, value, note, icon) }
    picture(Modifier.size(if (largeText) 104.dp else 152.dp, if (largeText) 128.dp else 188.dp))
}

/** A text on the page that helps with the next step. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text.glued(), modifier.padding(horizontal = 4.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Paragraph))

/** A quiet text under or next to something. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text.glued(), modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The background and the text color of a problem. The red of the dark theme is much louder than the one of the light theme, so it gets softer. */
val alarm: Pair<Color, Color>
    @Composable get() = MaterialTheme.colorScheme.run { (if (surface.luminance() < 0.5f) lerp(errorContainer, pageColor, 0.4f) else errorContainer) to onErrorContainer }

/** A risk or a problem that the owner has to read. It stands out through its color, not through its size. */
@Composable
fun Warning(text: String, title: String? = null) {
    val (tone, ink) = alarm
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased).background(tone).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        Symbol(R.drawable.ic_warning, "Warning", tint = ink)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            if (title != null) Text(title, color = ink, style = MaterialTheme.typography.titleMediumEmphasized)
            Text(text.glued(), color = ink, style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Paragraph))
        }
    }
}

/** Holds the messages of the app. A [Sheet] covers the page, so it shows them, too. */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** The place for the messages of the app. */
@Composable
fun Messages(state: SnackbarHostState, modifier: Modifier = Modifier) = SnackbarHost(state, modifier) { Snackbar(it, shape = MaterialTheme.shapes.large) }

/** Returns a function that tells what is gone, and offers to bring it back. */
@Composable
fun undo(): (text: String, restore: () -> Unit) -> Unit {
    val messages = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    return { text, restore ->
        // The message about an earlier deletion makes room.
        messages.currentSnackbarData?.dismiss()
        scope.launch { if (messages.showSnackbar(text, "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) restore() }
    }
}

/** A sheet from the bottom. Its color is the one of a box, so the boxes on it have the [pageColor]. The [content] gets a function that lets the sheet slide away, and then runs an action. */
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.(leave: (() -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var left by remember { mutableStateOf(false) }
    ModalBottomSheet(onClose, sheetState = state, containerColor = boxColor) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(20.dp)) {
            // A second tap while the sheet slides away must not run the action again.
            content { action ->
                if (!left) {
                    left = true
                    scope.launch { state.hide() }.invokeOnCompletion { action(); onClose() }
                }
            }
        }
        Messages(LocalSnackbar.current)
    }
}

/** Products to select on a [Sheet]. The row scrolls to the edges of the sheet. A few tiles stand at [align]. */
@Composable
fun PhotoRow(align: Alignment.Horizontal = Alignment.Start, tiles: @Composable RowScope.() -> Unit) = Row(
    Modifier.layout { measurable, limits ->
        val edge = 24.dp.roundToPx()
        val wide = limits.maxWidth + 2 * edge
        val row = measurable.measure(limits.copy(minWidth = wide, maxWidth = wide))
        layout(limits.maxWidth, row.height) { row.place(-edge, 0) }
    }.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp).height(IntrinsicSize.Max),
    Arrangement.spacedBy(8.dp, align), content = tiles,
)

@Composable
fun PhotoTile(name: String, selected: Boolean, onClick: () -> Unit, photo: @Composable (Modifier) -> Unit) {
    val tone by animateColorAsState(if (selected) Glow.fill else pageColor, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "tone")
    Column(
        Modifier.widthIn(120.dp, 220.dp).fillMaxHeight().clip(MaterialTheme.shapes.largeIncreased).background(tone).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
    ) {
        photo(Modifier.size(64.dp))
        Text(name, color = if (selected) Glow.ink else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A text field in the color of the rows. Fields that belong together share their corners, like rows. The keyboard runs [onDone]. */
@Composable
fun Field(
    text: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, index: Int = 0, count: Int = 1,
    help: String? = null, error: Boolean = false, options: KeyboardOptions = KeyboardOptions.Default, secret: Boolean = false, onDone: (() -> Unit)? = null,
) = TextField(
    text, onChange, modifier.fillMaxWidth(),
    label = { Text(label) },
    supportingText = help?.let { { Text(it.glued()) } },
    isError = error,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = options,
    keyboardActions = KeyboardActions(onDone = onDone?.let { { it() } }),
    singleLine = true,
    shape = ListItemDefaults.segmentedShapes(index, count).shape,
    colors = TextFieldDefaults.colors(
        focusedContainerColor = boxColor, unfocusedContainerColor = boxColor, errorContainerColor = boxColor,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
    ),
)

/** Gives a text field in a dialog or a sheet the focus, so the keyboard opens by itself. */
@Composable
fun Modifier.focusFirst(): Modifier {
    val focus = remember { FocusRequester() }
    // The keyboard opens only for a window with the focus, and a dialog gets it after its content.
    val window = LocalWindowInfo.current
    LaunchedEffect(window.isWindowFocused) { if (window.isWindowFocused) focus.requestFocus() }
    return focusRequester(focus)
}

/** The first row of a block about one device: the product, its name, and what the block does. */
@Composable
fun DeviceTitle(device: DeviceUi, note: String) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(boxColor).heightIn(min = 104.dp).padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    DevicePhoto(device, Modifier.size(56.dp, 88.dp))
    Column(Modifier.weight(1f)) {
        Text(device.name, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Note(note)
    }
}

/** The one main button of a screen. A second one next to it gets the [colors] of a tonal button. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, colors: ButtonColors = ButtonDefaults.buttonColors(), onClick: () -> Unit) =
    Button(onClick, ButtonDefaults.shapesFor(56.dp), modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, colors, contentPadding = ButtonDefaults.contentPaddingFor(56.dp)) {
        Text(text, style = ButtonDefaults.textStyleFor(56.dp), textAlign = TextAlign.Center)
    }

/** An icon in the shape that marks a tool, an empty page, or a verdict. */
@Composable
fun Badge(
    @DrawableRes id: Int,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    size: Dp = 48.dp,
) {
    Box(Modifier.size(size).clip(MaterialShapes.Cookie9Sided.toShape()).background(container), Alignment.Center) {
        Symbol(id, null, Modifier.size(size * 0.48f), content)
    }
}

fun LazyListScope.section(title: String) = item(key = "section $title", contentType = "section") { SectionTitle(title) }

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) = Text(
    title,
    modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmallEmphasized,
    color = Glow.ink,
)

/** A row that opens something or only shows a value. */
@Composable
fun InfoRow(
    title: String,
    index: Int,
    count: Int,
    help: String? = null,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    // Large text needs the whole width for the name of the value.
    if (largeText && value != null) return InfoRow(title, index, count, listOfNotNull(value, help).joinToString("\n"), null, icon, enabled, leading, trailing, onClick)
    val end: (@Composable () -> Unit)? = trailing
        ?: value?.let { { Text(it, style = MaterialTheme.typography.bodyMedium.tabular) } }
        ?: if (onClick != null) ({ Symbol(R.drawable.ic_keyboard_arrow_right, null) }) else null
    val start: (@Composable () -> Unit)? = leading ?: icon?.let { { Symbol(it, null) } }
    val support: (@Composable () -> Unit)? = help?.let { { Text(it.glued()) } }
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    if (onClick != null) {
        SegmentedListItem(onClick, shapes, enabled = enabled, leadingContent = start, trailingContent = end, supportingContent = support, colors = rowColors()) { Text(title) }
    } else {
        SegmentedListItem(shapes, enabled = enabled, leadingContent = start, trailingContent = end, supportingContent = support, colors = rowColors()) { Text(title) }
    }
}

@Composable
fun ToggleRow(
    title: String,
    on: Boolean,
    index: Int,
    count: Int,
    help: String? = null,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    SegmentedListItem(
        checked = on,
        onCheckedChange = {
            haptic.toggle(it)
            onChange(it)
        },
        // The switch shows the state. Another shape and color for the whole row would only add noise.
        shapes = ListItemDefaults.segmentedShapes(index, count).let { it.copy(selectedShape = it.shape) },
        enabled = enabled,
        leadingContent = leading,
        trailingContent = { Switch(on, onCheckedChange = null, enabled = enabled) },
        supportingContent = help?.let { { Text(it.glued()) } },
        colors = rowColors(),
    ) { Text(title) }
}

/** The colors of every row. A selected row looks like the others. */
@Composable
fun rowColors() = MaterialTheme.colorScheme.let {
    ListItemDefaults.segmentedColors(
        containerColor = boxColor,
        disabledContainerColor = boxColor,
        selectedContainerColor = boxColor,
        selectedContentColor = it.onSurface,
        selectedSupportingContentColor = it.onSurfaceVariant,
        selectedLeadingContentColor = it.onSurfaceVariant,
        selectedTrailingContentColor = it.onSurfaceVariant,
    )
}

/** Shows [control] as one row and passes a new value to [onChange]. */
@Composable
fun ControlRow(control: Control, index: Int, count: Int, enabled: Boolean, onChange: (Int) -> Unit) = when (control) {
    is Control.Toggle -> ToggleRow(control.title, control.on == true, index, count, control.help, enabled) { onChange(if (it) 1 else 0) }
    is Control.Choice -> ChoiceRow(control.title, control.options, control.value, index, count, control.help, enabled, onChange)
    is Control.Level -> LevelRow(control, index, count, enabled, onChange)
}

/** Short lists of options show as connected buttons. Longer lists open a menu. */
@Composable
fun ChoiceRow(
    title: String,
    options: List<Pair<Int, String>>,
    value: Int?,
    index: Int,
    count: Int,
    help: String? = null,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    val support: (@Composable () -> Unit)? = help?.let { { Text(it.glued()) } }
    if (options.size <= 4 && options.sumOf { it.second.length } <= 26) {
        SegmentedListItem(shapes, supportingContent = support, colors = rowColors()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title)
                ConnectedChoice(options, value, Modifier.fillMaxWidth(), enabled, onChange = onChange)
            }
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    SegmentedListItem(
        onClick = { open = true },
        shapes = shapes,
        enabled = enabled,
        colors = rowColors(),
        supportingContent = support,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(options.find { it.first == value }?.second ?: "Not reported", style = MaterialTheme.typography.bodyMedium)
                Symbol(R.drawable.ic_keyboard_arrow_down, null)
            }
            Menu(open, { open = false }, options.map { (id, label) -> Entry(label, id == value) { onChange(id) } })
        },
    ) { Text(title) }
}

/** A line of a [Menu]. A choice is [selected] or not, and a command has no such state. */
class Entry(val text: String, val selected: Boolean? = null, val icon: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

/** The menu of the element that holds it. The entry that is selected glows. */
@Composable
fun Menu(open: Boolean, onClose: () -> Unit, entries: List<Entry>) = DropdownMenuPopup(open, onClose) {
    DropdownMenuGroup(MenuDefaults.groupShapes(), containerColor = boxColor) {
        entries.forEachIndexed { i, entry ->
            val shapes = MenuDefaults.itemShape(i, entries.size)
            val text = @Composable { Text(entry.text) }
            val act = {
                onClose()
                entry.onClick()
            }
            if (entry.selected == null) DropdownMenuItem(act, text, shapes.shape, leadingIcon = entry.icon)
            else SelectableDropdownMenuItem(
                entry.selected, act, text, shapes, leadingIcon = entry.icon, selectedLeadingIcon = entry.icon,
                trailingContent = if (entry.selected) ({ Symbol(R.drawable.ic_check, null) }) else null,
                colors = MenuDefaults.selectableItemColors(containerColor = boxColor, selectedContainerColor = Glow.fill, selectedTextColor = Glow.ink, selectedLeadingIconColor = Glow.ink, selectedTrailingContentColor = Glow.ink),
            )
        }
    }
}

/** Connected buttons for a short list of options. Outside a box, they need the [container] color of a box. */
@Composable
fun ConnectedChoice(options: List<Pair<Int, String>>, value: Int?, modifier: Modifier = Modifier, enabled: Boolean = true, container: Color = pageColor, onChange: (Int) -> Unit) {
    // About 24 letters of normal size fit into one row of a phone that is 360 dp wide.
    val tight = options.sumOf { it.second.length } * LocalDensity.current.fontScale > LocalWindowInfo.current.containerDpSize.width / 15.dp
    val rows = options.chunked(if (tight) (options.size + 1) / 2 else options.size)
    Column(modifier) {
        for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            row.forEachIndexed { i, (id, label) ->
                ToggleButton(
                    checked = id == value,
                    onCheckedChange = { onChange(id) },
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    enabled = enabled,
                    colors = ToggleButtonDefaults.colors(containerColor = container, checkedContainerColor = Glow.fill, checkedContentColor = Glow.ink),
                    shapes = connectedShapes(i, row.size),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** Connected buttons that go on and off in the tones of power. TalkBack reads the [names]. */
@Composable
fun Toggles(labels: List<String>, on: (Int) -> Boolean, names: List<String> = labels, role: Role = Role.Checkbox, enabled: (Int) -> Boolean = { true }, onTap: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val tight = labels.maxOf { it.length } * labels.size * LocalDensity.current.fontScale > 36
    Column {
        for (row in labels.indices.chunked(if (tight) (labels.size + 1) / 2 else labels.size)) Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            for (i in row) ToggleButton(
                on(i), { haptic.toggle(it); onTap(i) }, Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = names[i]; this.role = role },
                enabled = enabled(i), shapes = connectedShapes(i - row.first(), row.size), contentPadding = PaddingValues(0.dp),
                colors = ToggleButtonDefaults.colors(containerColor = pageColor, checkedContainerColor = Glow.fill, checkedContentColor = Glow.ink),
            ) { Text(labels[i], maxLines = 1) }
        }
    }
}

/** The shapes of a button in a row of connected buttons. A button that has a row of its own looks the same on both sides. */
@Composable
fun connectedShapes(index: Int, count: Int) = when {
    count > 1 && index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    count > 1 && index == count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

@Composable
private fun LevelRow(control: Control.Level, index: Int, count: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val reported = control.value?.coerceIn(control.range)
    // The slider follows the finger, and the device gets one command at the end.
    var position by remember(reported) { mutableFloatStateOf((reported ?: control.range.first).toFloat()) }
    // After each command, the slider shows what the device says, because it can refuse a value.
    LaunchedEffect(enabled) { if (enabled) position = (reported ?: control.range.first).toFloat() }
    val value = (position / control.step).roundToInt() * control.step
    SegmentedListItem(
        ListItemDefaults.segmentedShapes(index, count),
        supportingContent = control.help?.let { { Text(it.glued()) } },
        colors = rowColors(),
    ) {
        Column {
            Row {
                Text(control.title, Modifier.weight(1f))
                Text(if (reported == null) "Not reported" else "$value ${control.unit}", style = MaterialTheme.typography.bodyMedium.tabular)
            }
            StepSlider(control.title, position, control.range.first..control.range.last, control.step, enabled, { onChange(value.coerceIn(control.range)) }) { position = it.toFloat() }
        }
    }
}

/** A slider over [range] in steps of [step]. The phone ticks at every step. [onEnd] runs when the finger leaves. */
@Composable
fun StepSlider(name: String, value: Float, range: IntRange, step: Int, enabled: Boolean = true, onEnd: (() -> Unit)? = null, onChange: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    var last by remember { mutableIntStateOf(value.roundToInt()) }
    Slider(
        value,
        {
            val next = range.first + ((it - range.first) / step).roundToInt() * step
            if (next != last) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            last = next
            onChange(next)
        },
        Modifier.semantics { contentDescription = name },
        enabled,
        range.first.toFloat()..range.last.toFloat(),
        ((range.last - range.first) / step - 1).coerceAtLeast(0),
        onEnd,
        // A dot for every step would only be noise.
        SliderDefaults.colors(Glow.mark, Glow.mark, inactiveTrackColor = Glow.track, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent, disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent),
    )
}

/** The small bump of a switch. */
fun HapticFeedback.toggle(on: Boolean) = performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

/** A switch inside a box. The whole line reacts to a tap. */
@Composable
fun SwitchLine(title: String, help: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).toggleable(on, role = Role.Switch) { haptic.toggle(it); onChange(it) }.padding(vertical = 8.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Note(help)
        }
        Switch(on, onCheckedChange = null)
    }
}

/** A box in the color of the lists, for content that is not a row. */
@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = boxColor, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.largeIncreased, color = color) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

/** Tells what a screen shows once it has content, and how to get there. A screen that shows a photo already needs no [icon]. */
@Composable
fun EmptyState(@DrawableRes icon: Int?, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = if (icon == null) 16.dp else 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon != null) {
            Badge(icon, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, 96.dp)
            Spacer(Modifier.height(24.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLargeEmphasized)
        Spacer(Modifier.height(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            action()
        }
    }
}
