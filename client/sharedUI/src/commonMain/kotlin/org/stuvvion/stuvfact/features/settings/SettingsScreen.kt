package org.stuvvion.stuvfact.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.stuvvion.stuvfact.core.auth.SessionUser
import org.stuvvion.stuvfact.ui.GlassCard
import org.stuvvion.stuvfact.ui.InfoRow
import org.stuvvion.stuvfact.ui.Screen
import org.stuvvion.stuvfact.ui.SectionTitle

/** Ajustes: identidad (Management), apariencia y cierre de sesión. La cuenta se administra en Management. */
@Composable
fun SettingsScreen(user: SessionUser, appearance: String, onAppearance: (String) -> Unit, onSignOut: () -> Unit) {
    Screen("Ajustes", "Cuenta y preferencias") {
        SectionTitle("Cuenta")
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InfoRow("Usuario", user.username)
                InfoRow("Rol en la organización", when (user.organizationRole) { "OWNER" -> "Administrador"; "MEMBER" -> "Operador"; else -> user.organizationRole ?: "—" })
            }
        }
        SectionTitle("Apariencia")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Sistema", "light" to "Claro", "dark" to "Oscuro").forEach { (v, label) ->
                if (appearance == v) Button(onClick = { onAppearance(v) }) { Text(label) } else OutlinedButton(onClick = { onAppearance(v) }) { Text(label) }
            }
        }
        SectionTitle("Sesión")
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Cerrar sesión", color = MaterialTheme.colorScheme.error) }
    }
}
