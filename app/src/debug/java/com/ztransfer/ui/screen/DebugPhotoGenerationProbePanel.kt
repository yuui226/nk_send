package com.ztransfer.ui.screen

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.ztransfer.diagnostics.PhotoLocationDiagnostics
import com.ztransfer.diagnostics.PreviewPhotoDeleteDiagnostics
import com.ztransfer.diagnostics.RatingDiagnostics
import com.ztransfer.diagnostics.StaConnectionDiagnostics
import com.ztransfer.diagnostics.ThumbnailDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ztransfer.ui.theme.AppTheme
import java.io.File

/** Debug 照片页默认显示删除诊断，其他诊断可按需切换。 */
@Composable
internal fun DebugPhotoGenerationProbePanel(
    modifier: Modifier = Modifier,
    onProbeRawRating: (suspend () -> String?)? = null,
    onProbeProtectionHeader: (suspend () -> String?)? = null,
    onProbeProtectionProperty: (suspend () -> String?)? = null,
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var open by remember { mutableStateOf(false) }
    var showOtherReports by remember { mutableStateOf(false) }
    var rawProbeRunning by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var logVersion by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    Box(modifier = modifier) {
        if (!open) {
            GlassButton(
                onClick = {
                    showOtherReports = false
                    open = true
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp)
                    .height(30.dp),
                shape = RoundedCornerShape(15.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                panel = true,
            ) {
                Icon(
                    Icons.Default.Timer,
                    contentDescription = null,
                    tint = colors.accentOrange,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "诊断日志",
                    color = colors.onBackground,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            fun currentReport(): String = if (showOtherReports) photoDiagnosticReport()
                else PreviewPhotoDeleteDiagnostics.report()
            val lines = if (showOtherReports) {
                remember(logVersion) { photoDiagnosticReport().split('\n') }
            } else {
                val deleteLines by PreviewPhotoDeleteDiagnostics.lines.collectAsState()
                deleteLines.ifEmpty { listOf(PreviewPhotoDeleteDiagnostics.report()) }
            }
            BackHandler { open = false }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { open = false },
            )
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = colors.glassSurfaceHeavy,
                border = BorderStroke(1.dp, colors.glassPanelBorder),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.82f),
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (showOtherReports) "其他照片诊断" else "删除照片诊断",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onBackground,
                            )
                            Text(
                                "遇到问题后分享日志",
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        GlassButton(
                            enabled = !sharing,
                            onClick = {
                                val report = currentReport()
                                val prefix = if (showOtherReports) "Shared-PhotoDiagnostics-" else "Shared-PhotoDeletion-"
                                sharing = true
                                scope.launch {
                                    try {
                                        shareDebugDiagnosticReport(context, report, prefix)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "分享失败，请重试", Toast.LENGTH_SHORT).show()
                                    } finally {
                                        sharing = false
                                    }
                                }
                            },
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = "分享 Debug 日志文件",
                                tint = colors.accentBlue,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        GlassButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(currentReport()))
                                Toast.makeText(context, "诊断日志已复制", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "复制 Debug 日志",
                                tint = colors.accentBlue,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        GlassButton(
                            onClick = {
                                if (showOtherReports) {
                                    RatingDiagnostics.clear()
                                    ThumbnailDiagnostics.clear()
                                    PhotoLocationDiagnostics.clear()
                                    StaConnectionDiagnostics.clear()
                                    logVersion++
                                } else {
                                    PreviewPhotoDeleteDiagnostics.clear()
                                }
                            },
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = "清空 Debug 日志",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        GlassButton(
                            onClick = { open = false },
                            contentPadding = PaddingValues(8.dp),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "关闭",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GlassButton(
                        onClick = { showOtherReports = !showOtherReports },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (showOtherReports) "返回删除诊断" else "其他诊断",
                            color = colors.accentBlue,
                            fontSize = 11.sp,
                        )
                    }
                    if (showOtherReports &&
                        (onProbeRawRating != null || onProbeProtectionHeader != null || onProbeProtectionProperty != null)
                    ) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onProbeRawRating != null) {
                                GlassButton(
                                    enabled = !rawProbeRunning,
                                    onClick = {
                                        rawProbeRunning = true
                                        scope.launch {
                                            try {
                                                onProbeRawRating()
                                            } finally {
                                                logVersion++
                                                rawProbeRunning = false
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        if (rawProbeRunning) "RAW 探测中…" else "探测 RAW 评级",
                                        color = colors.accentBlue,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            if (onProbeProtectionHeader != null) {
                                GlassButton(
                                    enabled = !rawProbeRunning,
                                    onClick = {
                                        rawProbeRunning = true
                                        scope.launch {
                                            try {
                                                onProbeProtectionHeader()
                                            } finally {
                                                logVersion++
                                                rawProbeRunning = false
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        if (rawProbeRunning) "保护头探测中…" else "探测保护头",
                                        color = colors.accentOrange,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            if (onProbeProtectionProperty != null) {
                                GlassButton(
                                    enabled = !rawProbeRunning,
                                    onClick = {
                                        rawProbeRunning = true
                                        scope.launch {
                                            try {
                                                onProbeProtectionProperty()
                                            } finally {
                                                logVersion++
                                                rawProbeRunning = false
                                            }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        if (rawProbeRunning) "属性探测中…" else "探测保护属性",
                                        color = colors.accentOrange,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        items(lines) { line ->
                            Text(
                                text = line,
                                color = when {
                                    "failed" in line || "error" in line || "blocked" in line -> colors.accentOrange
                                    "saved" in line || "result=Deleted" in line -> colors.statusConnected
                                    else -> Color.White.copy(alpha = 0.82f)
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                lineHeight = 12.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun photoDiagnosticReport(): String =
    StaConnectionDiagnostics.snapshot() + "\n\n" + ThumbnailDiagnostics.snapshot() + "\n\n" + RatingDiagnostics.snapshot() +
        "\n\n" + PhotoLocationDiagnostics.report()

internal suspend fun shareDebugDiagnosticReport(
    context: Context,
    report: String,
    prefix: String = "Shared-PhotoDiagnostics-",
) {
    val file = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "picture_control_reports")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create diagnostic report directory" }
        // Never overwrite: the receiving app can read this URI after another connection has started.
        File.createTempFile(prefix, ".txt", directory).apply {
            writeText(report, Charsets.UTF_8)
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.update-files", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("诊断日志", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "分享日志"))
}
