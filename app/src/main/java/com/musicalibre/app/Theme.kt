package com.musicalibre.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Colores tomados del logo de Ares
val AresNavy = Color(0xFF0B2A4A)
val AresBlue = Color(0xFF1B6BB8)
val AresSky = Color(0xFFDCEBFA)
val AresGold = Color(0xFFF2B705)
val AresGoldDark = Color(0xFFB8860B)
val AresBg = Color(0xFFF7FAFE)

val AresColors = lightColorScheme(
    primary = AresBlue,
    onPrimary = Color.White,
    primaryContainer = AresSky,
    onPrimaryContainer = AresNavy,
    secondary = AresGold,
    onSecondary = AresNavy,
    secondaryContainer = Color(0xFFFFEFB8),
    onSecondaryContainer = AresNavy,
    tertiary = AresGoldDark,
    background = AresBg,
    onBackground = AresNavy,
    surface = AresBg,
    onSurface = AresNavy,
    surfaceVariant = AresSky,
    onSurfaceVariant = AresNavy,
    outline = AresBlue
)

@Composable
fun AresHeader() {
    Column {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(painterResource(R.drawable.ares_logo), contentDescription = "Ares", modifier = Modifier.size(46.dp))
            Spacer(Modifier.width(10.dp))
            Text("ARES", color = AresNavy, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, letterSpacing = 3.sp)
            Spacer(Modifier.width(8.dp))
            Text("P2P", color = AresGoldDark, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        HorizontalDivider(color = AresGold, thickness = 2.dp)
    }
}
