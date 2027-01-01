package com.chimafok.todo.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TodoColors = darkColorScheme(
    primary = Color(0xFFC4FA70),
    onPrimary = Color(0xFF162206),
    primaryContainer = Color(0xFF334124),
    onPrimaryContainer = Color(0xFFE3FFBB),
    secondary = Color(0xFFC4FA70),
    secondaryContainer = Color(0xFF343E2A),
    onSecondaryContainer = Color(0xFFE3FFBB),
    tertiary = Color(0xFFC0B2FF),
    background = Color(0xFF0D0D0F),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF1B1B1F),
    surfaceDim = Color(0xFF0D0D0F),
    surfaceBright = Color(0xFF34343B),
    surfaceContainerLowest = Color(0xFF101012),
    surfaceContainerLow = Color(0xFF161619),
    surfaceContainer = Color(0xFF1B1B1F),
    surfaceContainerHigh = Color(0xFF252529),
    surfaceContainerHighest = Color(0xFF303036),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF292930),
    onSurfaceVariant = Color(0xFFADAEB6),
    outline = Color(0xFF76767F),
    outlineVariant = Color(0xFF39393F),
    error = Color(0xFFFF8A92),
)

private val TodoTypography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun TodoTheme(content: @Composable () -> Unit) {
    val locale = com.chimafok.todo.i18n.I18n.locale
    // Explicit text locales also invalidate paragraph/font caches when the app language changes.
    val typography = androidx.compose.runtime.remember(locale) {
        val locales = androidx.compose.ui.text.intl.LocaleList(com.chimafok.todo.i18n.resourceLocale(locale).toLanguageTag())
        TodoTypography.copy(
            displayLarge = TodoTypography.displayLarge.copy(localeList = locales),
            displayMedium = TodoTypography.displayMedium.copy(localeList = locales),
            displaySmall = TodoTypography.displaySmall.copy(localeList = locales),
            headlineLarge = TodoTypography.headlineLarge.copy(localeList = locales),
            headlineMedium = TodoTypography.headlineMedium.copy(localeList = locales),
            headlineSmall = TodoTypography.headlineSmall.copy(localeList = locales),
            titleLarge = TodoTypography.titleLarge.copy(localeList = locales),
            titleMedium = TodoTypography.titleMedium.copy(localeList = locales),
            titleSmall = TodoTypography.titleSmall.copy(localeList = locales),
            bodyLarge = TodoTypography.bodyLarge.copy(localeList = locales),
            bodyMedium = TodoTypography.bodyMedium.copy(localeList = locales),
            bodySmall = TodoTypography.bodySmall.copy(localeList = locales),
            labelLarge = TodoTypography.labelLarge.copy(localeList = locales),
            labelMedium = TodoTypography.labelMedium.copy(localeList = locales),
            labelSmall = TodoTypography.labelSmall.copy(localeList = locales),
        )
    }
    MaterialTheme(
        colorScheme = if (!com.chimafok.todo.ui.Appearance.light) TodoColors else androidx.compose.material3.lightColorScheme(
            primary=Color(0xFF326829),onPrimary=Color.White,secondary=Color(0xFF496544),
            primaryContainer=Color(0xFFD5F2C5),onPrimaryContainer=Color(0xFF12340C),
            secondaryContainer=Color(0xFFE1EEDB),onSecondaryContainer=Color(0xFF183818),
            background=Color(0xFFF5F6F1),surface=Color.White,surfaceContainer=Color(0xFFF7F9F4),
            onSurface=Color(0xFF19201D),onBackground=Color(0xFF19201D),onSurfaceVariant=Color(0xFF495448),
            outline=Color(0xFF72816E),outlineVariant=Color(0xFFD4DCD1)
        ),
        typography = typography,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
