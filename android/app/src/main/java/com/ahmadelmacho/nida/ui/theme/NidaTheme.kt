package com.ahmadelmacho.nida.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.ahmadelmacho.nida.core.TrackerStore
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.ThemeMode
import com.ahmadelmacho.nida.model.TimeFormat
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

@Immutable
data class NidaPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val accent: Color,
    val accentSoft: Color,
    val onTime: Color,
    val missed: Color,
    val border: Color,
    val fieldBorder: Color
)

val DarkNidaPalette = NidaPalette(
    isDark = true,
    bg = Color(0xFF0F0E0D),
    surface = Color(0xFF191815),
    surfaceRaised = Color(0xFF23211D),
    ink = Color(0xFFF5F2EB),
    ink2 = Color(0xFFACA69A),
    ink3 = Color(0xFF969084),
    accent = Color(0xFFE2A54C),
    accentSoft = Color(0xFF292116),
    onTime = Color(0xFF61BA84),
    missed = Color(0xFFDC7665),
    border = Color(0xFF2E2B26),
    fieldBorder = Color(0xFF767065)
)

val LightNidaPalette = NidaPalette(
    isDark = false,
    bg = Color(0xFFF4F2EC),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFF1EEE8),
    ink = Color(0xFF181613),
    ink2 = Color(0xFF5D584F),
    ink3 = Color(0xFF635D54),
    accent = Color(0xFF9C5C10),
    accentSoft = Color(0xFFF7EFE2),
    onTime = Color(0xFF26794D),
    missed = Color(0xFFBE4434),
    border = Color(0xFFE4DED4),
    fieldBorder = Color(0xFF847D72)
)

val LocalNidaPalette = staticCompositionLocalOf { DarkNidaPalette }

object NidaTextStyles {
    val tabularDisplay = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    )

    val tabularTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontFeatureSettings = "tnum"
    )

    val tabularBody = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum"
    )

    val tabularSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    )

    val tabularCaption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    )
}

private val NidaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun NidaTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }
    val palette = if (useDark) DarkNidaPalette else LightNidaPalette

    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.bg,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.accent,
            secondary = palette.onTime,
            onSecondary = palette.bg,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceRaised,
            onSurfaceVariant = palette.ink2,
            outline = palette.border,
            outlineVariant = palette.fieldBorder,
            error = palette.missed,
            onError = palette.bg
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.accent,
            secondary = palette.onTime,
            onSecondary = Color.White,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceRaised,
            onSurfaceVariant = palette.ink2,
            outline = palette.border,
            outlineVariant = palette.fieldBorder,
            error = palette.missed,
            onError = Color.White
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity()
            if (activity != null) {
                val controller = WindowCompat.getInsetsController(activity.window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(LocalNidaPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NidaTypography,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun formatClockMinutes(totalMinutes: Double, format: TimeFormat): String {
    val normalized = ((totalMinutes.roundToInt() % 1440) + 1440) % 1440
    val hour24 = normalized / 60
    val minute = normalized % 60
    return if (format == TimeFormat.H24) {
        "%02d:%02d".format(hour24, minute)
    } else {
        val period = if (hour24 < 12) "AM" else "PM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        "$hour12:${"%02d".format(minute)} $period"
    }
}

fun formatShortCountdown(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hours = clamped / 3600L
    val minutes = (clamped % 3600L) / 60L
    val seconds = clamped % 60L
    return when {
        hours > 0L -> "${hours}h ${"%02d".format(minutes)}m"
        minutes > 0L -> "${minutes}m ${"%02d".format(seconds)}s"
        else -> "${seconds}s"
    }
}

fun formatCoordinates(latitude: Double, longitude: Double): String {
    val ns = if (latitude >= 0.0) "N" else "S"
    val ew = if (longitude >= 0.0) "E" else "W"
    return "${"%.4f".format(abs(latitude))}° $ns, ${"%.4f".format(abs(longitude))}° $ew"
}

fun formatSizeKb(sizeKb: Int): String {
    if (sizeKb <= 0) return ""
    return if (sizeKb >= 1024) {
        val mb = floor((sizeKb / 1024.0) * 10.0) / 10.0
        "${"%.1f".format(mb)} MB"
    } else {
        "$sizeKb KB"
    }
}

fun lookupPrayerMark(
    marks: Map<String, PrayerMark>,
    dateIso: String,
    prayerId: PrayerId,
    schedule: DaySchedule?
): PrayerMark? {
    val lower = prayerId.name.lowercase()
    val saved = marks["$dateIso:$lower"]
        ?: marks["$dateIso:${prayerId.name}"]
        ?: marks["$dateIso|$lower"]
        ?: marks["$dateIso|${prayerId.name}"]
    return TrackerStore.effectiveMark(saved, TrackerStore.isExpired(dateIso, prayerId, schedule))
}
