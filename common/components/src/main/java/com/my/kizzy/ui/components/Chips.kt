package com.my.kizzy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class Chips(
    val title: String,
    val url: String
)

val chips =  listOf(
    Chips("Discord", "https://discord.gg/nz7txVDx9U"),
    Chips("YouTube", "https://youtube.com/@axionapp.offcial?si=u3IL13T0dnIpzOV0"),
    Chips("AXION Website", "https://axion.site.je/index.html#download")
)
@Composable
fun ChipSection() {
    val uriHandler = LocalUriHandler.current
    LazyRow {
        items(chips.size) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(start = 15.dp, top = 15.dp, bottom = 15.dp)
                    .clickable {
                        uriHandler.openUri(chips[it].url)
                    }
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF6D28D9), Color(0xFF3B1D7A))
                        )
                    )
                    .padding(horizontal = 22.dp, vertical = 12.dp)
            )
            {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                )
                {
                    Text(
                        text = chips[it].title,
                        color = Color.White,
                    )
                }
            }
        }
    }
}