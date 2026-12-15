package com.my.kizzy.feature_home.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.accompanist.flowlayout.FlowMainAxisAlignment
import com.google.accompanist.flowlayout.FlowRow
import com.google.accompanist.flowlayout.SizeMode
import com.my.kizzy.resources.R
import com.my.kizzy.preference.Prefs
import com.my.kizzy.ui.components.KSwitch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Features(
    homeItems: List<HomeFeature> = emptyList(),
    onRewardedEnable: (onRewardEarned: () -> Unit) -> Unit = { onRewardEarned -> onRewardEarned() },
    onValueUpdate: (Int) -> Unit
) {
    var pendingRewardToggle by remember { mutableStateOf<Pair<Int, HomeFeature>?>(null) }
    val uriHandler = LocalUriHandler.current
    val cardWidth = (LocalConfiguration.current.screenWidthDp.dp - 40.dp) / 2
    val inactiveBrush = Brush.linearGradient(
        listOf(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.surface
        )
    )
    val activeBrush = Brush.linearGradient(
        listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
            MaterialTheme.colorScheme.surface
        )
    )

    FlowRow(
        mainAxisSize = SizeMode.Expand,
        mainAxisAlignment = FlowMainAxisAlignment.SpaceBetween
    ) {
        homeItems.forEachIndexed { index, feature ->
            val card: @Composable () -> Unit = {
                Box(
                    modifier = Modifier
                        .size(width = cardWidth, height = cardWidth * 0.94f)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (feature.isChecked) activeBrush else inactiveBrush)
                        .clickable { feature.route?.let(feature.onClick) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(
                                        alpha = if (feature.isChecked) 0.22f else 0.12f
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(id = feature.icon),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                        Text(
                            text = feature.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (feature.showSwitch) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (feature.isChecked) stringResource(R.string.android_on)
                                    else stringResource(R.string.android_off),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (feature.isChecked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                KSwitch(
                                    checked = feature.isChecked,
                                    modifier = Modifier.rotate(-90f),
                                    onClick = {
                                        val enable = !feature.isChecked
                                        if (enable && feature.requiresReward && !Prefs.isAdFree()) {
                                            pendingRewardToggle = index to feature
                                        } else {
                                            feature.onCheckedChange(enable)
                                            onValueUpdate(index)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (feature.tooltipText.isNotBlank()) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                    state = rememberTooltipState(),
                    tooltip = {
                        RichTooltip(
                            title = { Text(feature.title) },
                            text = { Text(feature.tooltipText) },
                            action = {
                                TextButton(
                                    onClick = { uriHandler.openUri(feature.featureDocsLink) }
                                ) {
                                    Text(stringResource(R.string.learn_more))
                                }
                            }
                        )
                    }
                ) {
                    card()
                }
            } else {
                card()
            }
        }
    }

    val pendingReward = pendingRewardToggle
    if (pendingReward != null) {
        val featureIndex = pendingReward.first
        val feature = pendingReward.second
        AlertDialog(
            onDismissRequest = { pendingRewardToggle = null },
            title = { Text("Watch an ad to enable ${feature.title}?") },
            text = {
                Text(
                    "Watch the rewarded ad to completion to turn on ${feature.title}. " +
                        "If you close it early, the feature will stay off."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRewardToggle = null
                        onRewardedEnable {
                            feature.onCheckedChange(true)
                            onValueUpdate(featureIndex)
                        }
                    }
                ) {
                    Text("Watch ad")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRewardToggle = null }) {
                    Text("Not now")
                }
            }
        )
    }
}
