package com.homecommand.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HCCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(HC.Card)
            .border(1.dp, HC.Line, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 3.dp, height = 16.dp).background(LocalAccent.current.color, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), color = HC.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                if (subtitle != null) Text(subtitle, color = HC.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
        content()
    }
}

@Composable
fun HCButton(
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val a = LocalAccent.current
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) a.color else HC.Card2)
            .border(1.dp, if (active) a.color else HC.Line, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (active) a.onAccent else if (enabled) HC.Text else HC.Faint,
            fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Pill(text: String, dot: Color? = null, active: Boolean = false, onClick: (() -> Unit)? = null) {
    val a = LocalAccent.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) a.soft else HC.Card2)
            .border(1.dp, if (active) a.color else HC.Line, RoundedCornerShape(50))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) { Box(Modifier.size(9.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(7.dp)) }
        Text(text, color = if (active) HC.Text else HC.Dim, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun StatusDot(ok: Boolean?) {
    val a = LocalAccent.current
    Box(Modifier.size(8.dp).clip(CircleShape).background(when (ok) { true -> a.color; false -> HC.Warn; null -> HC.Faint }))
}

@Composable
fun accentSliderColors(): SliderColors {
    val a = LocalAccent.current
    return SliderDefaults.colors(thumbColor = a.color, activeTrackColor = a.color, inactiveTrackColor = HC.Line, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)
}

@Composable
fun accentSwitchColors(): SwitchColors {
    val a = LocalAccent.current
    return SwitchDefaults.colors(
        checkedThumbColor = a.onAccent, checkedTrackColor = a.color, checkedBorderColor = a.color,
        uncheckedThumbColor = HC.Dim, uncheckedTrackColor = HC.Card2, uncheckedBorderColor = HC.Line,
    )
}

@Composable
fun hcFieldColors(): TextFieldColors {
    val a = LocalAccent.current
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = a.color, unfocusedBorderColor = HC.Line, cursorColor = a.color,
        focusedLabelColor = a.text, unfocusedLabelColor = HC.Dim,
        focusedTextColor = HC.Text, unfocusedTextColor = HC.Text,
        focusedContainerColor = HC.Bg, unfocusedContainerColor = HC.Bg,
    )
}
