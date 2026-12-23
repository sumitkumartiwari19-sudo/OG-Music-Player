package com.skt.music.redesign

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal val SettingsBg = Color(0xFF0A0A0A)
internal val SettingsCardBg = Color(0xFF171717)
internal val SettingsDividerColor = Color(0xFF242424)
internal val SettingsTopCircleBg = Color(0xFF1C1C1C)
internal val SettingsSearchBg = Color(0xFF161616)

/** Neutral dark Settings scaffold (no album-art tint). */
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().background(SettingsBg).statusBarsPadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Box(
                Modifier.align(Alignment.CenterStart).size(52.dp).clip(CircleShape).background(SettingsTopCircleBg).bounceClick(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.ArrowBack, "Back", tint = Color.White, modifier = Modifier.size(24.dp)) }
            Text(
                title,
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center)
            )
            if (trailing != null) {
                Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
            }
        }
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 40.dp)
                .navigationBarsPadding(),
            content = content
        )
    }
}

/** Staggered fade + slide-up 16dp entrance respecting LocalMotion.reduce. */
@Composable
fun StaggerItem(index: Int, content: @Composable () -> Unit) {
    val motion = LocalMotion.current
    val slidePx = with(LocalDensity.current) { 16.dp.toPx() }
    var visible by remember { mutableStateOf(motion.reduce) }
    LaunchedEffect(motion.reduce) {
        if (motion.reduce) {
            visible = true
        } else {
            delay(motion.ms(index * 45).toLong())
            visible = true
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(320), easing = EmphasizedDecelerate),
        label = "stagger_alpha"
    )
    val offsetY by animateFloatAsState(
        targetValue = if (visible) 0f else slidePx,
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(320), easing = EmphasizedDecelerate),
        label = "stagger_y"
    )
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha
            translationY = offsetY
        }
    ) {
        content()
    }
}

@Composable
fun SettingsGroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 7.dp).clip(RoundedCornerShape(22.dp)).background(SettingsCardBg),
        content = content
    )
}

@Composable
fun SettingsDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.5.dp).background(SettingsDividerColor))
}

@Composable
fun SectionLabel(text: String) =
    Text(
        text,
        color = Color.White.copy(alpha = 0.55f),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 2.dp)
    )

/** 28dp circular neutral reset button shown only when control value != default. */
@Composable
fun ResetMiniButton(visible: Boolean, onReset: () -> Unit) {
    val motion = LocalMotion.current
    AnimatedVisibility(
        visible = visible,
        enter = if (motion.reduce) fadeIn(snap()) else fadeIn(tween(motion.ms(180))) + scaleIn(tween(motion.ms(200), easing = EmphasizedDecelerate), initialScale = 0.6f),
        exit = if (motion.reduce) fadeOut(snap()) else fadeOut(tween(motion.ms(140))) + scaleOut(tween(motion.ms(140)), targetScale = 0.6f)
    ) {
        Box(
            Modifier
                .padding(end = 8.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .bounceClick(onClick = onReset),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.RestartAlt,
                contentDescription = "Reset to default",
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** "Reset this page" row placed at the bottom of every Settings category page. */
@Composable
fun ResetPageRow(enabled: Boolean, onReset: () -> Unit) {
    SettingsGroupCard(modifier = Modifier.padding(top = 6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.38f)
                .then(if (enabled) Modifier.bounceClick(onClick = onReset) else Modifier)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.RestartAlt, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(
                "Reset this page",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** NavRow with icon in 36dp rounded-square tinted tile that scales to 0.92 on press. */
@Composable
fun NavRow(icon: ImageVector, title: String, subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val motion = LocalMotion.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val hapticsLevel = LocalSettings.current.haptics
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val tileScale by animateFloatAsState(
        targetValue = if (pressed && !motion.reduce && enabled) MotionTokens.PRESS_SCALE else 1f,
        animationSpec = motion.bounceSpring(),
        label = "nav_tile_scale"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(
                interactionSource = src,
                indication = null,
                enabled = enabled,
                onClick = {
                    SktHaptics.perform(ctx, view, hapticsLevel)
                    onClick()
                }
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(36.dp)
                .graphicsLayer { scaleX = tileScale; scaleY = tileScale }
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) SubText(subtitle, 12.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = Color.White.copy(alpha = 0.45f))
    }
}

/** Custom spring-animated pill SwitchRow with per-control ResetMiniButton. */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    default: Boolean = checked,
    onChange: (Boolean) -> Unit
) {
    val motion = LocalMotion.current
    val trackColor by animateColorAsState(
        targetValue = if (checked) Color.White else Color(0xFF333333),
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(200)),
        label = "sw_track"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) SettingsBg else Color(0xFF8A8A8A),
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(200)),
        label = "sw_thumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = if (motion.reduce) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "sw_offset"
    )
    Row(
        Modifier.fillMaxWidth().bounceClick { onChange(!checked) }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                ResetMiniButton(visible = checked != default) { onChange(default) }
            }
            if (subtitle != null) SubText(subtitle, 12.sp)
        }
        Box(
            Modifier
                .width(50.dp)
                .height(28.dp)
                .clip(CircleShape)
                .background(trackColor)
                .padding(3.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .offset(x = thumbOffset)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(thumbColor)
            )
        }
    }
}

/** SliderRow with vertical value slide animation, step haptics, smooth reset, and ResetMiniButton. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SliderRow(
    title: String,
    value: Int,
    range: IntRange,
    unit: String = "",
    default: Int = value,
    step: Int = 1,
    valueLabel: ((Int) -> String)? = null,
    subtitle: String? = null,
    onChange: (Int) -> Unit
) {
    val motion = LocalMotion.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val hapticsLevel = LocalSettings.current.haptics
    val safeStep = step.coerceAtLeast(1)

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(value.toFloat()) }
    var lastTickValue by remember { mutableIntStateOf(value) }

    val animValue by animateFloatAsState(
        targetValue = if (dragging) dragValue else value.toFloat(),
        animationSpec = if (dragging || motion.reduce) snap() else tween(motion.ms(220), easing = EmphasizedDecelerate),
        label = "slider_anim"
    )

    fun quantize(raw: Float): Int {
        val steps = ((raw - range.first) / safeStep).roundToInt()
        return (range.first + steps * safeStep).coerceIn(range.first, range.last)
    }

    val shownInt = quantize(if (dragging) dragValue else animValue)
    val displayText = valueLabel?.invoke(shownInt) ?: "$shownInt$unit"

    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            ResetMiniButton(visible = value != default) {
                dragging = false
                lastTickValue = default
                onChange(default)
            }
            AnimatedContent(
                targetState = displayText,
                transitionSpec = {
                    if (motion.reduce) fadeIn(snap()) togetherWith fadeOut(snap())
                    else (slideInVertically(tween(motion.ms(160))) { it / 2 } + fadeIn(tween(motion.ms(160)))) togetherWith
                        (slideOutVertically(tween(motion.ms(140))) { -it / 2 } + fadeOut(tween(motion.ms(140))))
                },
                label = "slider_val"
            ) { txt ->
                Text(txt, color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (subtitle != null) {
            SubText(subtitle, 12.sp)
        }
        Slider(
            value = if (dragging) dragValue else animValue,
            onValueChange = { raw ->
                if (!dragging) {
                    dragging = true
                    lastTickValue = value
                }
                dragValue = raw
                val q = quantize(raw)
                if (q != lastTickValue) {
                    lastTickValue = q
                    SktHaptics.perform(ctx, view, if (hapticsLevel < 0) -1 else 0)
                }
            },
            onValueChangeFinished = {
                val q = quantize(dragValue)
                dragging = false
                onChange(q)
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.20f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            ),
            thumb = {
                Box(
                    Modifier
                        .width(4.dp)
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        )
    }
}

/** ChipRow with 200ms animated selection colors and ResetMiniButton. */
@Composable
fun <T> ChipRow(
    title: String,
    options: List<T>,
    selected: T,
    default: T = selected,
    label: (T) -> String,
    hapticOnPick: Boolean = true,
    onPick: (T) -> Unit
) {
    val motion = LocalMotion.current
    Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            ResetMiniButton(visible = selected != default) { onPick(default) }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(options) { _, o ->
                val sel = o == selected
                val bg by animateColorAsState(
                    targetValue = if (sel) Color.White else Color(0xFF262626),
                    animationSpec = if (motion.reduce) snap() else tween(motion.ms(200)),
                    label = "chip_bg"
                )
                val fg by animateColorAsState(
                    targetValue = if (sel) Color.Black else Color.White,
                    animationSpec = if (motion.reduce) snap() else tween(motion.ms(200)),
                    label = "chip_fg"
                )
                Text(
                    label(o),
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bg)
                        .bounceClick(haptic = hapticOnPick) { onPick(o) }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }
    }
}

/** Neutral text input row used for Musixmatch token and Your name. */
@Composable
fun SettingsTextFieldRow(
    title: String,
    value: String,
    placeholder: String,
    isPassword: Boolean = false,
    onValueChange: (String) -> Unit
) {
    var reveal by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF242424))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                cursorBrush = SolidColor(Color.White),
                visualTransformation = if (isPassword && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                decorationBox = { inner ->
                    if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.42f), fontSize = 14.sp)
                    inner()
                },
                modifier = Modifier.weight(1f)
            )
            if (isPassword) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).bounceClick { reveal = !reveal },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (reveal) "Hide token" else "Show token",
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/** Neutral Settings dialog with fade + scale from 0.92 (200 ms), respecting LocalMotion.reduce. */
@Composable
fun SettingsDialog(
    onDismiss: () -> Unit,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    val motion = LocalMotion.current
    var shown by remember { mutableStateOf(motion.reduce) }
    LaunchedEffect(Unit) { shown = true }
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(200), easing = EmphasizedDecelerate),
        label = "dlg_alpha"
    )
    val scale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.92f,
        animationSpec = if (motion.reduce) snap() else tween(motion.ms(200), easing = EmphasizedDecelerate),
        label = "dlg_scale"
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = true)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    this.alpha = alpha
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(24.dp))
                .background(SettingsCardBg)
                .padding(22.dp)
        ) {
            Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            content()
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (dismissButton != null) {
                    dismissButton()
                    Spacer(Modifier.width(8.dp))
                }
                confirmButton()
            }
        }
    }
}
