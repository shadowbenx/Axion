package com.my.kizzy.feature_home.recap

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.my.kizzy.feature_rpc_base.recap.UsageRecap
import com.my.kizzy.feature_rpc_base.recap.WeeklyRecap
import com.my.kizzy.feature_rpc_base.recap.RecapPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecapScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(UsageRecap.hasUsageAccess(context)) }
    var selectedPeriod by remember { mutableStateOf(RecapPeriod.DAILY) }

    // Re-check the permission when the user comes back from the settings screen.
    val owner = context as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAccess = UsageRecap.hasUsageAccess(context)
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val recap by produceState<WeeklyRecap?>(initialValue = null, hasAccess, selectedPeriod) {
        while (true) {
            value = if (hasAccess) {
                withContext(Dispatchers.Default) { UsageRecap.forPeriod(context, selectedPeriod) }
            } else null
            delay(15_000L)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recap", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBackPressed) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val r = recap
                    if (r != null) {
                        IconButton(onClick = { shareRecap(context, r, selectedPeriod) }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val r = recap
            when {
                !hasAccess -> NeedAccessCard(context)
                r == null -> Text("Loading your recap...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RecapPeriod.values().forEach { period ->
                            if (selectedPeriod == period) {
                                Button(onClick = { selectedPeriod = period }, modifier = Modifier.weight(1f)) {
                                    Text(period.label)
                                }
                            } else {
                                androidx.compose.material3.OutlinedButton(
                                    onClick = { selectedPeriod = period },
                                    modifier = Modifier.weight(1f)
                                ) { Text(period.label) }
                            }
                        }
                    }
                    RecapContent(r, selectedPeriod, onShare = { shareRecap(context, r, selectedPeriod) })
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun NeedAccessCard(context: Context) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Usage access needed", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "AXION reads how long you use each app to build your recap. " +
                        "Everything stays on your phone.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("Open usage access settings") }
        }
    }
}

@Composable
private fun RecapContent(r: WeeklyRecap, period: RecapPeriod, onShare: () -> Unit) {
    // Hero card
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(
                if (period == RecapPeriod.DAILY) "TODAY" else if (period == RecapPeriod.WEEKLY) "LAST 7 DAYS" else "LAST 30 DAYS",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                UsageRecap.formatDuration(r.totalMillis),
                fontSize = 40.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                "Average ${UsageRecap.formatDuration(r.dailyAverageMillis)} per day",
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }

    // Daily bars
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(if (period == RecapPeriod.DAILY) "Today's app usage" else "Daily screen time", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(12.dp))
            val max = (r.days.maxOfOrNull { it.millis } ?: 1L).coerceAtLeast(1L)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                r.days.forEachIndexed { i, d ->
                    val isToday = i == r.days.lastIndex
                    val fraction = (d.millis.toFloat() / max.toFloat()).coerceIn(0.04f, 1f)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                    ) {
                        Text(
                            UsageRecap.formatDuration(d.millis),
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .width(if (r.days.size > 10) 6.dp else 22.dp)
                                .height((100 * fraction).dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isToday) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                )
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            d.dayLabel,
                            fontSize = 11.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }

    // Top apps
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (period == RecapPeriod.DAILY) "Apps used today" else "Apps used", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (r.topApps.isEmpty()) {
                Text("No usage recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val top = (r.topApps.firstOrNull()?.millis ?: 1L).coerceAtLeast(1L)
            r.topApps.forEachIndexed { i, app ->
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${i + 1}. ${app.label}", fontWeight = FontWeight.Medium)
                        Text(
                            UsageRecap.formatDuration(app.millis),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { app.millis.toFloat() / top.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                }
            }
        }
    }

    Button(onClick = onShare, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Share, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Share my recap")
    }
}

private fun shareRecap(context: Context, recap: WeeklyRecap, period: RecapPeriod) {
    val width = 1080
    val rowHeight = 92
    val height = 900 + recap.topApps.size * rowHeight
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val background = android.graphics.Color.rgb(13, 10, 23)
    val panel = android.graphics.Color.rgb(29, 23, 45)
    val white = android.graphics.Color.rgb(250, 248, 255)
    val muted = android.graphics.Color.rgb(183, 173, 204)
    val accent = android.graphics.Color.rgb(167, 139, 250)
    canvas.drawColor(background)

    paint.color = panel
    canvas.drawRoundRect(RectF(48f, 48f, 1032f, height - 48f), 42f, 42f, paint)

    fun drawText(value: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false) {
        paint.color = color
        paint.textSize = size
        paint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        canvas.drawText(value, x, y, paint)
    }

    drawText("axion", 92f, 145f, 54f, accent, true)
    drawText("${period.label.uppercase()} SCREEN-TIME RECAP", 92f, 215f, 27f, muted, true)
    drawText(if (period == RecapPeriod.DAILY) "TODAY" else if (period == RecapPeriod.WEEKLY) "LAST 7 DAYS" else "LAST 30 DAYS", 92f, 320f, 25f, muted, true)
    drawText(UsageRecap.formatDuration(recap.totalMillis), 92f, 405f, 76f, white, true)
    drawText("Daily average  •  ${UsageRecap.formatDuration(recap.dailyAverageMillis)}", 92f, 465f, 27f, muted)

    paint.color = accent
    canvas.drawRoundRect(RectF(92f, 515f, 988f, 520f), 3f, 3f, paint)
    drawText("APP USAGE", 92f, 590f, 27f, muted, true)

    var y = 675f
    recap.topApps.forEachIndexed { index, app ->
        drawText("${index + 1}. ${app.label.take(34)}", 92f, y, 29f, white, true)
        drawText(UsageRecap.formatDuration(app.millis), 760f, y, 27f, accent, true)
        val barWidth = (app.millis.toFloat() / (recap.topApps.maxOfOrNull { it.millis } ?: 1L).coerceAtLeast(1L) * 896f)
            .coerceIn(0f, 896f)
        paint.color = android.graphics.Color.rgb(65, 53, 88)
        canvas.drawRoundRect(RectF(92f, y + 22f, 988f, y + 34f), 6f, 6f, paint)
        paint.color = accent
        canvas.drawRoundRect(RectF(92f, y + 22f, 92f + barWidth, y + 34f), 6f, 6f, paint)
        y += rowHeight.toFloat()
    }
    drawText("Generated with axion", 92f, (height - 100).toFloat(), 24f, muted)

    val directory = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(directory, "axion-recap.png")
    FileOutputStream(file).use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) }
    bitmap.recycle()

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_SUBJECT, "My AXION ${period.label.lowercase()} recap")
        putExtra(Intent.EXTRA_TEXT, UsageRecap.shareText(recap, period))
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "AXION weekly recap", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share recap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
