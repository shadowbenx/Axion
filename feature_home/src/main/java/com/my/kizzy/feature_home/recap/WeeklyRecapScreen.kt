package com.my.kizzy.feature_home.recap

import android.content.Context
import android.content.Intent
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
import androidx.compose.material3.FilterChip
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyRecapScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(UsageRecap.hasUsageAccess(context)) }
    var selectedDays by remember { mutableStateOf(7) }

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

    val recap by produceState<WeeklyRecap?>(initialValue = null, hasAccess, selectedDays) {
        value = if (hasAccess) {
            withContext(Dispatchers.Default) { UsageRecap.forDays(context, selectedDays) }
        } else null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Usage Recap", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBackPressed) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val r = recap
                    if (r != null) {
                        IconButton(onClick = { shareRecap(context, r) }) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = selectedDays == 1,
                    onClick = { selectedDays = 1 },
                    label = { Text("Daily") }
                )
                FilterChip(
                    selected = selectedDays == 7,
                    onClick = { selectedDays = 7 },
                    label = { Text("Weekly") }
                )
            }
            val r = recap
            when {
                !hasAccess -> NeedAccessCard(context)
                r == null -> Text(
                    if (selectedDays == 1) "Loading today's usage..." else "Loading your week...",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> RecapContent(r, selectedDays, onShare = { shareRecap(context, r) })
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
                "AXION reads how long you use each app to build your weekly recap. " +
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
private fun RecapContent(r: WeeklyRecap, selectedDays: Int, onShare: () -> Unit) {
    // Hero card
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(
                if (selectedDays == 1) "TODAY" else "LAST 7 DAYS",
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
                if (selectedDays == 1) "Your total app usage today" else "Average ${UsageRecap.formatDuration(r.dailyAverageMillis)} per day",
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
            Text(if (selectedDays == 1) "Today's screen time" else "Daily screen time", fontWeight = FontWeight.Bold, fontSize = 16.sp)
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
                                .width(22.dp)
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
            Text("Top apps", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (r.topApps.isEmpty()) {
                Text("Apps used for more than 30 minutes will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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

private fun shareRecap(context: Context, recap: WeeklyRecap) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(
            Intent.EXTRA_SUBJECT,
            if (recap.days.size == 1) "My AXION daily recap" else "My AXION weekly recap"
        )
        putExtra(Intent.EXTRA_TEXT, UsageRecap.shareText(recap))
    }
    context.startActivity(Intent.createChooser(send, "Share recap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
