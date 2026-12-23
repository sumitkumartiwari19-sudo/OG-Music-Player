package com.skt.music.redesign

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.skt.music.BuildConfig
import com.skt.music.update.AppUpdateManager
import com.skt.music.update.UpdateState
import com.skt.music.util.UpdateChecker
import com.skt.music.util.UpdateInfo
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

private sealed interface MdBlock {
    data class Heading(val text: AnnotatedString) : MdBlock
    data class Bullet(val text: AnnotatedString) : MdBlock
    data class Paragraph(val text: AnnotatedString) : MdBlock
    object Gap : MdBlock
}

private val mdLinkRegex = Regex("""\[([^\]]+)]\(([^)]+)\)""")

private fun parseInlineMarkdown(raw: String): AnnotatedString {
    val cleaned = mdLinkRegex.replace(raw) { it.groupValues[1] }
    return buildAnnotatedString {
        var i = 0
        while (i < cleaned.length) {
            if (i + 1 < cleaned.length && cleaned[i] == '*' && cleaned[i + 1] == '*') {
                val end = cleaned.indexOf("**", i + 2)
                if (end != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) {
                        append(cleaned.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            append(cleaned[i])
            i++
        }
    }
}

private fun parseChangelogBlocks(markdown: String): List<MdBlock> {
    if (markdown.isBlank()) return emptyList()
    val lines = markdown.replace("\r\n", "\n").split('\n')
    val out = ArrayList<MdBlock>(lines.size)
    for (rawLine in lines) {
        val trimmed = rawLine.trim()
        when {
            trimmed.isEmpty() -> {
                if (out.isNotEmpty() && out.last() !is MdBlock.Gap) {
                    out.add(MdBlock.Gap)
                }
            }
            trimmed.startsWith("## ") -> {
                out.add(MdBlock.Heading(parseInlineMarkdown(trimmed.removePrefix("## ").trim())))
            }
            trimmed.startsWith("# ") -> {
                out.add(MdBlock.Heading(parseInlineMarkdown(trimmed.removePrefix("# ").trim())))
            }
            trimmed.startsWith("- ") -> {
                out.add(MdBlock.Bullet(parseInlineMarkdown(trimmed.removePrefix("- ").trim())))
            }
            trimmed.startsWith("* ") -> {
                out.add(MdBlock.Bullet(parseInlineMarkdown(trimmed.removePrefix("* ").trim())))
            }
            else -> {
                out.add(MdBlock.Paragraph(parseInlineMarkdown(trimmed)))
            }
        }
    }
    while (out.lastOrNull() is MdBlock.Gap) {
        out.removeAt(out.lastIndex)
    }
    return out
}

private fun formatMegabytes(bytes: Long): String {
    if (bytes <= 0L) return "0.0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun formatReleaseDate(iso: String): String {
    if (iso.isBlank()) return "—"
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val date = parser.parse(iso) ?: return iso.take(10)
        SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(date)
    } catch (_: Exception) {
        iso.take(10)
    }
}

private fun openUrlInBrowser(ctx: Context, url: String) {
    try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        Toast.makeText(ctx, "No browser app found", Toast.LENGTH_SHORT).show()
    }
}

/** Looper-style UpdateSheet with in-app download + FileProvider/PackageInstaller install. */
@Composable
fun UpdateSheet(
    updateManager: AppUpdateManager,
    store: SktSettingsStore,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val pal = LocalPalette.current
    val scope = rememberCoroutineScope()
    val state by updateManager.updateState.collectAsState()
    val latestInfo by updateManager.latestInfo.collectAsState()

    var showInfoDialog by remember { mutableStateOf(false) }
    var awaitingInstallPermission by remember { mutableStateOf(false) }

    // If opened while Idle, kick off a check immediately.
    LaunchedEffect(Unit) {
        if (updateManager.updateState.value is UpdateState.Idle) {
            updateManager.checkForUpdates(isManual = true)
        }
    }

    // Resume directly into install once unknown-sources permission is granted.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingInstallPermission) {
                awaitingInstallPermission = false
                if (updateManager.canRequestPackageInstalls() &&
                    updateManager.updateState.value is UpdateState.ReadyToInstall
                ) {
                    updateManager.install()
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val activeIconIdx = remember(ctx) { readActiveAppIcon(ctx) }
    val activeIconOpt = remember(activeIconIdx) {
        APP_ICON_OPTIONS.firstOrNull { it.id == activeIconIdx } ?: APP_ICON_OPTIONS.first()
    }

    val activeInfo: UpdateInfo? = when (val st = state) {
        is UpdateState.Available -> st.info
        is UpdateState.Downloading -> st.info
        is UpdateState.ReadyToInstall -> st.info
        is UpdateState.Error -> st.installInfo ?: latestInfo
        else -> latestInfo
    }

    val displayVersion = remember(state, activeInfo) {
        val raw = when (state) {
            is UpdateState.Available,
            is UpdateState.Downloading,
            is UpdateState.ReadyToInstall,
            is UpdateState.Installing -> activeInfo?.latestVersion ?: BuildConfig.VERSION_NAME
            else -> activeInfo?.takeIf { it.isUpdateAvailable }?.latestVersion ?: BuildConfig.VERSION_NAME
        }
        raw.trim().removePrefix("v").removePrefix("V")
    }

    val statusText = when (val st = state) {
        is UpdateState.Checking -> "Checking..."
        is UpdateState.UpToDate, is UpdateState.Idle -> "Already latest"
        is UpdateState.Available -> "Update available"
        is UpdateState.Downloading -> "Downloading update"
        is UpdateState.ReadyToInstall, is UpdateState.Installing -> "Ready to install"
        is UpdateState.Error -> when {
            st.installFile != null -> "Install failed"
            st.isDownloadFailure -> "Download failed"
            else -> "Check failed"
        }
    }

    val releaseUrl = activeInfo?.releaseUrl?.takeIf { it.isNotBlank() } ?: UpdateChecker.RELEASES_PAGE_URL
    val changelogText = remember(state, activeInfo) {
        val notes = activeInfo?.changelog?.trim().orEmpty()
        when (val st = state) {
            is UpdateState.Error -> if (notes.isNotBlank()) "${st.message}\n\n$notes" else st.message
            is UpdateState.Checking -> notes.ifBlank { "Checking GitHub Releases for the latest version..." }
            is UpdateState.UpToDate, is UpdateState.Idle -> notes.ifBlank { "You are on the latest version of OG Music Player." }
            else -> notes.ifBlank { "Bug fixes and performance improvements." }
        }
    }
    val blocks = remember(changelogText) { parseChangelogBlocks(changelogText) }

    SktSheet(onDismiss = onDismiss) { dismiss ->
        val baseDensity = LocalDensity.current
        val cappedDensity = remember(baseDensity) {
            Density(baseDensity.density, baseDensity.fontScale.coerceAtMost(1.15f))
        }
        CompositionLocalProvider(LocalDensity provides cappedDensity) {
            // SktSheet already provides drag-handle bottom spacing (18dp) and bottom padding (16dp + nav bar inset).
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colorResource(activeIconOpt.bgRes)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(activeIconOpt.fgRes),
                            contentDescription = "OG Music Player",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.requiredSize(56.dp * 1.5f)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 14.dp, end = 8.dp)
                    ) {
                        Text(
                            text = statusText,
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "v",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                text = displayVersion,
                                color = Color.White,
                                fontSize = 28.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alignByBaseline()
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .bounceClick { showInfoDialog = true }
                            .semantics { contentDescription = "Update details" }
                            .testTag("update_info_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(SheetCircleBtnBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "i",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Section header + 1dp divider
                Spacer(Modifier.height(20.dp))
                Text(
                    text = "What changed on v$displayVersion",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.12f))
                )

                // Scrollable Markdown changelog with 16dp DstIn bottom fade mask
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 150.dp)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val fadePx = 16.dp.toPx().coerceAtMost(size.height)
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Black, Color.Transparent),
                                    startY = size.height - fadePx,
                                    endY = size.height
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 10.dp, bottom = 18.dp)
                    ) {
                        val baseColor = Color.White.copy(alpha = 0.80f)
                        blocks.forEach { block ->
                            when (block) {
                                is MdBlock.Heading -> {
                                    Text(
                                        text = block.text,
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                                is MdBlock.Bullet -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 4.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "•",
                                            color = baseColor,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            modifier = Modifier.width(12.dp)
                                        )
                                        Text(
                                            text = block.text,
                                            color = baseColor,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                is MdBlock.Paragraph -> {
                                    Text(
                                        text = block.text,
                                        color = baseColor,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    )
                                }
                                MdBlock.Gap -> {
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }

                // Conditional download progress bar
                val dlState = state as? UpdateState.Downloading
                if (dlState != null) {
                    Spacer(Modifier.height(12.dp))
                    val animProgress by animateFloatAsState(
                        targetValue = dlState.progress.coerceIn(0f, 1f),
                        animationSpec = tween(200),
                        label = "update_progress"
                    )
                    val accent = ensureReadable(pal.accent)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF222224))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(animProgress)
                                .clip(CircleShape)
                                .background(accent)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val pct = (dlState.progress.coerceIn(0f, 1f) * 100f).toInt()
                    val sizeLabel = if (dlState.totalBytes > 0L) {
                        "${formatMegabytes(dlState.downloadedBytes)} / ${formatMegabytes(dlState.totalBytes)} \u00B7 $pct%"
                    } else {
                        "${formatMegabytes(dlState.downloadedBytes)} \u00B7 $pct%"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Downloading update",
                            color = SheetSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = sizeLabel,
                            color = SheetSecondary,
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                } else {
                    Spacer(Modifier.height(16.dp))
                }

                // Main action button (52dp height, 16dp corner, 15sp SemiBold white)
                val showSpinner = state is UpdateState.Downloading || state is UpdateState.Installing
                val mainLabel = when (state) {
                    is UpdateState.UpToDate, is UpdateState.Idle -> "Check again"
                    is UpdateState.Checking -> "Checking..."
                    is UpdateState.Available -> "Download update"
                    is UpdateState.Downloading -> "Downloading update (Cancel)"
                    is UpdateState.ReadyToInstall -> "Install here."
                    is UpdateState.Installing -> "Installing..."
                    is UpdateState.Error -> "Retry"
                }
                val mainEnabled = state !is UpdateState.Checking && state !is UpdateState.Installing
                val isResumed = rememberIsResumed()
                val spinAngle = if (showSpinner && isResumed && !LocalMotion.current.reduce) {
                    val spinInf = rememberInfiniteTransition(label = "upd_btn_spin")
                    spinInf.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
                        label = "spin_angle"
                    ).value
                } else {
                    0f
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(SheetCardDark)
                        .then(
                            if (mainEnabled) Modifier.bounceClick {
                                when (val st = state) {
                                    is UpdateState.UpToDate, is UpdateState.Idle -> {
                                        updateManager.checkForUpdates(isManual = true)
                                    }
                                    is UpdateState.Available -> {
                                        updateManager.download(st.info)
                                    }
                                    is UpdateState.Downloading -> {
                                        updateManager.cancelDownload()
                                    }
                                    is UpdateState.ReadyToInstall -> {
                                        if (!updateManager.canRequestPackageInstalls()) {
                                            awaitingInstallPermission = true
                                            updateManager.openUnknownSourcesSettings()
                                            Toast.makeText(
                                                ctx,
                                                "Allow installs from this source, then return",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            updateManager.install()
                                        }
                                    }
                                    is UpdateState.Error -> {
                                        updateManager.retry()
                                    }
                                    else -> {}
                                }
                            } else Modifier
                        )
                        .padding(horizontal = 16.dp)
                        .testTag("update_main_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (showSpinner) {
                            Canvas(Modifier.size(18.dp)) {
                                val strokeW = 2.2.dp.toPx()
                                drawArc(
                                    color = Color.White.copy(alpha = 0.22f),
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = Stroke(width = strokeW)
                                )
                                drawArc(
                                    color = Color.White,
                                    startAngle = spinAngle,
                                    sweepAngle = 100f,
                                    useCenter = false,
                                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        var labelSizeSp by remember(mainLabel) { mutableFloatStateOf(15f) }
                        Text(
                            text = mainLabel,
                            color = if (mainEnabled || showSpinner) Color.White else Color.White.copy(alpha = 0.55f),
                            fontSize = labelSizeSp.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { res ->
                                if (res.didOverflowWidth && labelSizeSp > 13f) {
                                    labelSizeSp = (labelSizeSp - 0.5f).coerceAtLeast(13f)
                                }
                            }
                        )
                    }
                }

                // Bottom row ("Open in web" | "No thanks")
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .bounceClick { openUrlInBrowser(ctx, releaseUrl) }
                            .testTag("update_open_web_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Open in web",
                            color = Color(0xFF9A9AA0),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .bounceClick {
                                val avail = state as? UpdateState.Available
                                if (avail != null) {
                                    scope.launch { store.setSkippedUpdateVersion(avail.info.latestVersion) }
                                }
                                dismiss()
                            }
                            .testTag("update_no_thanks_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No thanks",
                            color = Color(0xFF9A9AA0),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            containerColor = SheetCardDark,
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.85f),
            title = {
                Text(
                    text = "Update details",
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoRow("Installed", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    InfoRow("Latest", "v$displayVersion")
                    InfoRow("Release date", formatReleaseDate(activeInfo?.publishedAt.orEmpty()))
                    InfoRow(
                        "APK size",
                        activeInfo?.apkSize?.takeIf { it > 0L }?.let(::formatMegabytes) ?: "—"
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = releaseUrl,
                        color = ensureReadable(pal.accent),
                        fontSize = 13.sp,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .bounceClick { openUrlInBrowser(ctx, releaseUrl) }
                            .padding(vertical = 4.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("Close", color = Color.White)
                }
            }
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = SheetSecondary, fontSize = 14.sp)
        Text(
            value,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}
