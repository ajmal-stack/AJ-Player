package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.model.AppThemeMode

private val KinoDarkColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = Color(0xFF1F1200),
    primaryContainer = AmberGoldDeep,
    onPrimaryContainer = AmberGoldSoft,
    secondary = IceTeal,
    onSecondary = Color(0xFF00201E),
    secondaryContainer = IceTealDeep,
    onSecondaryContainer = IceTeal,
    tertiary = CoralAlert,
    onTertiary = Color(0xFF2C0000),
    tertiaryContainer = CoralDeep,
    onTertiaryContainer = CoralAlert,
    background = ObsidianBg,
    onBackground = TextLight,
    surface = SlateSurface,
    onSurface = TextLight,
    surfaceVariant = SlateElevated,
    onSurfaceVariant = TextMutedDark,
    surfaceContainerLowest = Color(0xFF080A0E),
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateElevated,
    surfaceContainerHigh = SlateHighlight,
    surfaceContainerHighest = Color(0xFF2F394D),
    outline = OutlineDark,
    outlineVariant = Color(0xFF1E2430),
    error = CoralAlert,
    onError = Color(0xFF2C0000),
)

private val KinoLightColorScheme = lightColorScheme(
    primary = BurnishedAmber,
    onPrimary = Color.White,
    primaryContainer = AmberTintLight,
    onPrimaryContainer = Color(0xFF3A2000),
    secondary = DeepTeal,
    onSecondary = Color.White,
    secondaryContainer = TealTintLight,
    onSecondaryContainer = Color(0xFF002F2B),
    tertiary = CrimsonLight,
    onTertiary = Color.White,
    background = AlabasterBg,
    onBackground = TextInk,
    surface = PaperSurface,
    onSurface = TextInk,
    surfaceVariant = StoneContainer,
    onSurfaceVariant = TextMutedLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF3F1EC),
    surfaceContainer = StoneContainer,
    surfaceContainerHigh = StoneElevated,
    surfaceContainerHighest = Color(0xFFDAD6CC),
    outline = OutlineLight,
    outlineVariant = Color(0xFFE5E2DA),
    error = CrimsonLight,
    onError = Color.White,
)

private val KinoAmoledColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = Color(0xFF1F1200),
    primaryContainer = AmberGoldDeep,
    onPrimaryContainer = AmberGoldSoft,
    secondary = IceTeal,
    onSecondary = Color(0xFF00201E),
    secondaryContainer = IceTealDeep,
    onSecondaryContainer = IceTeal,
    tertiary = CoralAlert,
    onTertiary = Color(0xFF2C0000),
    tertiaryContainer = CoralDeep,
    onTertiaryContainer = CoralAlert,
    background = AmoledBlack,
    onBackground = TextLight,
    surface = AmoledBlack,
    onSurface = TextLight,
    surfaceVariant = AmoledElevated,
    onSurfaceVariant = TextMutedDark,
    surfaceContainerLowest = AmoledBlack,
    surfaceContainerLow = AmoledSurface,
    surfaceContainer = AmoledElevated,
    surfaceContainerHigh = AmoledHighlight,
    surfaceContainerHighest = Color(0xFF242731),
    outline = AmoledOutline,
    outlineVariant = Color(0xFF16181E),
    error = CoralAlert,
    onError = Color(0xFF2C0000),
)

val KinoShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun KinoPlayTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useLightBars: Boolean
    val colorScheme = when (themeMode) {
        AppThemeMode.SYSTEM -> {
            useLightBars = !systemDark
            if (systemDark) KinoDarkColorScheme else KinoLightColorScheme
        }
        AppThemeMode.LIGHT -> {
            useLightBars = true
            KinoLightColorScheme
        }
        AppThemeMode.DARK -> {
            useLightBars = false
            KinoDarkColorScheme
        }
        AppThemeMode.AMOLED -> {
            useLightBars = false
            KinoAmoledColorScheme
        }
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = useLightBars
                controller.isAppearanceLightNavigationBars = useLightBars
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = KinoShapes,
        content = content,
    )
}
