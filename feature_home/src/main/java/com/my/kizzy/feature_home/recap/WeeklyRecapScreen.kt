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
import androidx.compose.foundation.clickable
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
    var selectedDayIndex by remember(period) { mutableStateOf(r.days.lastIndex.coerceAtLeast(0)) }
    // Hero card
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(
                if (period == RecapPeriod.DAILY) "TODAY" else "LAST 7 DAYS",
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

    // Weekly chart only; daily recap stays focused on the app list.
    if (period == RecapPeriod.WEEKLY) {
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
                                .clickable { selectedDayIndex = i }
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
    }

    if (period == RecapPeriod.WEEKLY) {
        val selectedDay = r.days.getOrNull(selectedDayIndex)
        if (selectedDay != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Apps used on ${selectedDay.dayLabel}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (selectedDay.topApps.isEmpty()) {
                        Text("No app usage recorded for this day.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        selectedDay.topApps.forEachIndexed { index, app ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${index + 1}. ${app.label}", fontWeight = FontWeight.Medium)
                                Text(UsageRecap.formatDuration(app.millis), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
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
    val pageWidth = 612
    val pageHeight = maxOf(792, 430 + recap.topApps.size * 48 + 100)
    val background = android.graphics.Color.rgb(13, 10, 23)
    val panel = android.graphics.Color.rgb(29, 23, 45)
    val white = android.graphics.Color.rgb(250, 248, 255)
    val muted = android.graphics.Color.rgb(183, 173, 204)
    val accent = android.graphics.Color.rgb(167, 139, 250)

    val bitmap = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(background)
    paint.color = panel
    canvas.drawRoundRect(RectF(24f, 24f, 588f, (pageHeight - 24).toFloat()), 22f, 22f, paint)

    fun drawRecapText(value: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false) {
        paint.color = color
        paint.textSize = size
        paint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        canvas.drawText(value, x, y, paint)
    }

    drawRecapText("AXION", 54f, 82f, 30f, accent, true)
    drawRecapText("${period.label.uppercase()} SCREEN-TIME RECAP", 54f, 112f, 13f, muted, true)
    drawRecapText(if (period == RecapPeriod.DAILY) "TODAY" else "LAST 7 DAYS", 54f, 180f, 13f, muted, true)
    drawRecapText(UsageRecap.formatDuration(recap.totalMillis), 54f, 238f, 42f, white, true)
    drawRecapText("Daily average  •  ${UsageRecap.formatDuration(recap.dailyAverageMillis)}", 54f, 270f, 14f, muted)
    drawRecapText("APP USAGE", 54f, 330f, 14f, muted, true)

    var y = 380f
    recap.topApps.forEachIndexed { index, app ->
        drawRecapText("${index + 1}. ${app.label.take(28)}", 54f, y, 15f, white, true)
        drawRecapText(UsageRecap.formatDuration(app.millis), 460f, y, 14f, accent, true)
        val ratio = app.millis.toFloat() / (recap.topApps.firstOrNull()?.millis ?: 1L).coerceAtLeast(1L)
        paint.color = android.graphics.Color.rgb(65, 53, 88)
        canvas.drawRoundRect(RectF(54f, y + 10f, 558f, y + 17f), 4f, 4f, paint)
        paint.color = accent
        canvas.drawRoundRect(RectF(54f, y + 10f, 54f + 504f * ratio.coerceIn(0f, 1f), y + 17f), 4f, 4f, paint)
        y += 48f
    }
    drawRecapText("axion.site.je  •  © 2026 AXION", 54f, (pageHeight - 45).toFloat(), 11f, muted)

    val directory = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(directory, "axion-recap.png")
    FileOutputStream(file).use { output ->
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
            bitmap.recycle()
            throw IllegalStateException("Could not create recap image.")
        }
    }
    bitmap.recycle()

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_SUBJECT, "My AXION ${period.label.lowercase()} recap")
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "AXION recap PNG", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share recap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
