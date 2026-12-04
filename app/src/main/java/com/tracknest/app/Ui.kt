package com.tracknest.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 48 dp touch target around a 36 dp round icon button. */
@Composable
fun IconBtn(icon: ImageVector, desc: String, tint: Color = Ink.Text, bg: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Icon(icon, desc, Modifier.size(22.dp), tint = if (enabled) tint else Ink.Line)
        }
    }
}

/** Compact pill with a >= 48 dp tall hit area; [on] fills it with [color]. */
@Composable
fun Pill(label: String, on: Boolean, desc: String = label, color: Color = Ink.Accent, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .semantics { contentDescription = desc }.clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).background(if (on) color else Ink.Raised)
                .border(1.dp, if (on) color else Ink.Line, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) Ink.OnAccent else Ink.Text, maxLines = 1) }
    }
}
