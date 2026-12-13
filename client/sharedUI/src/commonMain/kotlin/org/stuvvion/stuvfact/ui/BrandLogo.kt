package org.stuvvion.stuvfact.ui

import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import manager.sharedui.generated.resources.Res
import manager.sharedui.generated.resources.stuvvion_logo
import manager.sharedui.generated.resources.stuvvion_logo_dark
import org.jetbrains.compose.resources.painterResource

/** Full logo; switches to the inverted version on dark backgrounds (follows the in-app theme). */
@Composable
fun BrandLogo(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Image(painterResource(if (dark) Res.drawable.stuvvion_logo_dark else Res.drawable.stuvvion_logo), "Stuvvion", modifier)
}
