package org.stuvvion.stuvfact.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Liquid Glass (guía iOS/iPadOS 27) en Compose: superficies translúcidas con degradado, borde de luz especular
 * y radios grandes sobre un fondo con orbes. Compose no ofrece blur de fondo multiplataforma; el efecto se logra
 * con capas translúcidas sobre el fondo ambiente.
 */
val LocalGlassDark = compositionLocalOf { false }


// Paleta de StuvGraph (tokens oklch de Studio convertidos a sRGB): terracota como primario sobre blanco cálido, grafito de texto.
private val Terracotta = Color(0xFFA34E2F)
private val TerracottaDark = Color(0xFFDE8E69)

private fun light(): ColorScheme = lightColorScheme(
    primary = Terracotta, onPrimary = Color.White, primaryContainer = Color(0xFFFBECE4), onPrimaryContainer = Color(0xFF6E321C),
    secondary = Color(0xFF555B64), background = Color(0xFFFBFAF8), onBackground = Color(0xFF0E1116),
    surface = Color.White, onSurface = Color(0xFF0E1116), surfaceVariant = Color(0xFFF3F0EB), onSurfaceVariant = Color(0xFF555B64),
    error = Color(0xFFB3261D), outline = Color(0xFFE1DDD8), outlineVariant = Color(0xFFE1DDD8),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFF3F0EB),
)

private fun dark(): ColorScheme = darkColorScheme(
    primary = TerracottaDark, onPrimary = Color(0xFF3A1A0D), primaryContainer = Color(0xFF4A2616), onPrimaryContainer = Color(0xFFFBECE4),
    secondary = Color(0xFFB4B8BF), background = Color(0xFF0B0D12), onBackground = Color(0xFFF3F1EE),
    surface = Color(0xFF15181E), onSurface = Color(0xFFF3F1EE), surfaceVariant = Color(0xFF1C2027), onSurfaceVariant = Color(0xFFB4B8BF),
    error = Color(0xFFFF8A80), outline = Color(0xFF2F3339), outlineVariant = Color(0xFF2F3339),
    surfaceContainer = Color(0xFF15181E), surfaceContainerHigh = Color(0xFF1C2027), surfaceContainerHighest = Color(0xFF242932),
)

/** `appearance`: "system" | "light" | "dark". */
@Composable
fun GlassTheme(appearance: String = "system", content: @Composable () -> Unit) {
    val dark = when (appearance) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(16.dp),
    )
    CompositionLocalProvider(LocalGlassDark provides dark) {
        MaterialTheme(colorScheme = if (dark) dark() else light(), shapes = shapes, content = content)
    }
}

/** Fondo de pantalla: liso, como Studio (sin orbes). Se mantiene el nombre para no tocar las pantallas. */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
}

/** Tarjeta sólida con borde fino (estilo Studio). Sustituye a `Card`: el contenido aporta su propio padding. */
@Composable
fun GlassCard(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp), content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outline, shape),
        content = content,
    )
}

@Composable
fun GlassPill(modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val bg = if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer, shape) else Modifier
    val click = if (onClick != null) Modifier.clickable(remember { MutableInteractionSource() }, null) { onClick() } else Modifier
    Box(modifier.clip(shape).then(bg).then(click), contentAlignment = Alignment.Center) { content() }
}

class TabItem(val key: String, val label: String, val glyph: String)

/** Barra flotante inferior de cristal con selector "gota" (como en las capturas de referencia). */
@Composable
fun GlassTabBar(items: List<TabItem>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { t ->
            val on = t.key == selected
            GlassPill(Modifier.weight(1f), selected = on, onClick = { onSelect(t.key) }) {
                Column(Modifier.padding(vertical = 8.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t.glyph, fontSize = 18.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(t.label, fontSize = 11.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun toneOf(v: String): Color = when (v) {
    "AUTHORIZED", "CONFIRMED", "NORMAL" -> Color(0xFF206B43)
    "VALIDATION_FAILED", "NOT_AUTHORIZED", "RETURNED", "FAILED", "REJECTED", "CONTINGENCY" -> Color(0xFFB3261D)
    "SUBMISSION_UNCERTAIN", "PROCESSING", "SUBMITTED", "REQUESTED", "FILED_IN_SRI", "EXPIRED" -> Color(0xFF7A5200)
    else -> Color(0xFF555B64)
}

/** Etiqueta de estado con tono semántico. */
@Composable
fun StatusChip(value: String, label: String = statusLabel(value)) {
    val c = toneOf(value)
    Box(Modifier.clip(CircleShape).background(c.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c)
    }
}

/** Encabezado de sección dentro de una pantalla. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

/** Fila clave/valor ancho completo dentro de una GlassCard. */
@Composable
fun GlassRow(title: String, subtitle: String? = null, trailing: @Composable () -> Unit = {}, onClick: (() -> Unit)? = null) {
    val click = if (onClick != null) Modifier.clickable { onClick() } else Modifier
    Row(Modifier.fillMaxWidth().then(click).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}
