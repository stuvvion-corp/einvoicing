package org.stuvvion.stuvfact.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.stuvvion.stuvfact.core.auth.SessionUser
import org.stuvvion.stuvfact.di.AppContainer
import org.stuvvion.stuvfact.features.invoicing.CatalogScreen
import org.stuvvion.stuvfact.features.invoicing.ContactsScreen
import org.stuvvion.stuvfact.features.invoicing.DocumentDetailScreen
import org.stuvvion.stuvfact.features.invoicing.DocumentsScreen
import org.stuvvion.stuvfact.features.invoicing.HomeScreen
import org.stuvvion.stuvfact.features.invoicing.IssuersScreen
import org.stuvvion.stuvfact.features.invoicing.NewInvoiceScreen
import org.stuvvion.stuvfact.features.settings.SettingsScreen
import org.stuvvion.stuvfact.ui.GlassCard
import org.stuvvion.stuvfact.ui.GlassRow
import org.stuvvion.stuvfact.ui.GlassTabBar
import org.stuvvion.stuvfact.ui.TabItem

enum class Route(val title: String, val glyph: String) {
    Home("Inicio", "▦"), NewInvoice("Facturar", "＋"), Documents("Comprobantes", "▤"),
    Contacts("Contactos", "☺"), Catalog("Catálogo", "◍"), Issuers("Emisores", "✎"), Settings("Ajustes", "⚙"),
}

private val PRIMARY = listOf(Route.Home, Route.NewInvoice, Route.Documents)
private const val MORE = "more"

/**
 * Navegación: barra flotante de cristal con 3 destinos + "Más". Todo miembro de la organización emite y consulta; las acciones
 * administrativas (emisores, anulación) se muestran solo a OWNER, y el backend las vuelve a autorizar.
 */
@Composable
fun AppNavigation(user: SessionUser, container: AppContainer, appearance: String, onAppearance: (String) -> Unit, onSignOut: () -> Unit) {
    val isOwner = user.organizationRole == "OWNER"
    val secondary = Route.entries.filter { it !in PRIMARY }
    var route by remember { mutableStateOf<Route?>(Route.Home) } // null = pantalla "Más"
    var document by remember { mutableStateOf<String?>(null) }
    val selected = when { route == null -> MORE; route in PRIMARY -> route!!.name; else -> MORE }
    val tabs = PRIMARY.map { TabItem(it.name, it.title, it.glyph) } + TabItem(MORE, "Más", "⋯")
    val open = { id: String -> document = id }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            val r = route
            val doc = document
            if (doc != null || (r != null && r !in PRIMARY)) {
                val back = if (doc != null) "‹ Volver" else "‹ Más"
                Row(Modifier.fillMaxWidth().clickable { if (doc != null) document = null else route = null }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(back, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                if (doc != null) DocumentDetailScreen(container, doc, isOwner)
                else when (r) {
                    null -> MoreScreen(user, secondary, onPick = { route = it })
                    Route.Home -> HomeScreen(container, user, onNewInvoice = { route = Route.NewInvoice }, onOpen = open)
                    Route.NewInvoice -> NewInvoiceScreen(container, onEmitted = { id -> route = Route.Documents; document = id })
                    Route.Documents -> DocumentsScreen(container, onOpen = open)
                    Route.Contacts -> ContactsScreen(container)
                    Route.Catalog -> CatalogScreen(container)
                    Route.Issuers -> IssuersScreen(container, isOwner)
                    Route.Settings -> SettingsScreen(user, appearance, onAppearance, onSignOut)
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                GlassTabBar(tabs, selected, onSelect = { k -> document = null; route = if (k == MORE) null else Route.valueOf(k) }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun MoreScreen(user: SessionUser, routes: List<Route>, onPick: (Route) -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Más", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(user.username, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        GlassCard(Modifier.fillMaxWidth()) {
            routes.forEach { r ->
                GlassRow(r.title, trailing = { Text(r.glyph, fontSize = 18.sp, color = MaterialTheme.colorScheme.primary) }, onClick = { onPick(r) })
            }
        }
    }
}
