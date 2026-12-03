package top.literpan.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE7FF),
    onPrimaryContainer = Color(0xFF0A2E73),
    secondary = Color(0xFF5B6472),
    background = Color(0xFFF7F8FA),
    onBackground = Color(0xFF111827),
    surface = Color.White,
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFF0F2F5),
    onSurfaceVariant = Color(0xFF5B6472),
    outline = Color(0xFFD9DEE7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7BA0FF),
    onPrimary = Color(0xFF0A2E73),
    primaryContainer = Color(0xFF1B2A4A),
    onPrimaryContainer = Color(0xFFDDE7FF),
    secondary = Color(0xFFB8C0CC),
    background = Color(0xFF0F1216),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF171B21),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF212831),
    onSurfaceVariant = Color(0xFFB8C0CC),
    outline = Color(0xFF3A424D),
)

@Composable
fun LiterpanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
