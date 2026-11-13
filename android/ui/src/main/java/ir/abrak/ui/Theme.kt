package ir.abrak.ui

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

/** Palette from the approved mockup. */
object Palette {
    val Ink = Color(0xFF141B2D)
    val Sub = Color(0xFF5B6478)
    val Ground = Color(0xFFF2F4F8)
    /** Parent app canvas (lavender) and its hero header. */
    val Lavender = Color(0xFFF4F2FF)
    val HeroDeep = Color(0xFF5262DA)
    val Card = Color(0xFFFFFFFF)
    val Indigo = Color(0xFF3B4CCA)
    val Green = Color(0xFF12A37F)
    val GreenText = Color(0xFF0B7A5C)
    val GreenSoft = Color(0xFFE6F5EF)
    val Orange = Color(0xFFE07B2E)
    val OrangeText = Color(0xFF8A4416)
    val OrangeSoft = Color(0xFFFCEBDD)
    val Cream = Color(0xFFFFF4EA)
    val Violet = Color(0xFF6C5CE0)
    val VioletSoft = Color(0xFFECEBFB)

    // Child app (teen, dark)
    val Night = Color(0xFF0F1324)
    val NightCard = Color(0xFF171C33)
    val NightTrack = Color(0xFF1C2340)
    val NightSub = Color(0xFFA6AEC6)
    val Mint = Color(0xFF3DDBA8)
    val Peach = Color(0xFFFFB27A)
    val Lilac = Color(0xFFB9AEFF)

    // Child app (kid, lock screen)
    val Sky = Color(0xFF1B2559)
    val SkyHill = Color(0xFF232F6B)
    val SkyButton = Color(0xFF2A3678)
    val Moon = Color(0xFFFFE2A3)
    val Sun = Color(0xFFFFD58A)
    val Cloud = Color(0xFFF4F1FF)
    val Blush = Color(0xFFFFB8C6)

    // Child app, kid look by day: a bright candy sky.
    val SunnyTop = Color(0xFF6EA8FF)
    val SunnyMid = Color(0xFFA99BFF)
    val SunnyBottom = Color(0xFFFFC6E0)
    val Navy = Color(0xFF1E2A78)
    val NavySub = Color(0xFF4E559A)
    val Lemon = Color(0xFFFFC93C)
    val Candy = Color(0xFFFF5C8A)
    val CandySoft = Color(0xFFFFE3EC)
    val Honey = Color(0xFFF5A300)
    val HoneySoft = Color(0xFFFFF1C9)
    val Aqua = Color(0xFF12B88A)
    val AquaSoft = Color(0xFFD9F8EE)
    val Grape = Color(0xFF7B5CFF)
    val GrapeSoft = Color(0xFFE6E0FF)
    val Ocean = Color(0xFF2F8CFF)
    val OceanSoft = Color(0xFFDDF0FF)

    // Child app, teen look by day: aurora dusk with neon accents.
    val AuroraTop = Color(0xFF1F1A5C)
    val AuroraMid = Color(0xFF4B2296)
    val AuroraBottom = Color(0xFFB0306E)
    val AuroraSub = Color(0xFFD9D2FF)
    val NeonCyan = Color(0xFF3DE0FF)
    val NeonLime = Color(0xFFB6F36A)
    val NeonPink = Color(0xFFFF6FB5)
    val NeonOrange = Color(0xFFFFB347)
    val NeonViolet = Color(0xFFA78BFF)
}

/**
 * Vazirmatn is bundled by CI (scripts/fetch-fonts.sh) into res/font. If a
 * local build doesn't have it, fall back to the system font instead of
 * failing to compile.
 */
@SuppressLint("DiscouragedApi")
fun vazirmatn(context: Context): FontFamily {
    fun id(name: String) = context.resources.getIdentifier(name, "font", context.packageName)
    val fonts = listOf(
        "vazirmatn_regular" to FontWeight.Normal,
        "vazirmatn_medium" to FontWeight.Medium,
        "vazirmatn_bold" to FontWeight.Bold,
        "vazirmatn_extrabold" to FontWeight.ExtraBold,
    ).mapNotNull { (n, w) -> id(n).takeIf { it != 0 }?.let { Font(it, w) } }
    return if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
}

private fun typography(f: FontFamily) = Typography(
    displayLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.ExtraBold, fontSize = 52.sp, lineHeight = 60.sp),
    headlineLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontFamily = f, fontSize = 15.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = f, fontSize = 13.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = f, fontSize = 11.sp),
)

/**
 * KID and TEEN are the night looks (lock, bedtime, kiosk); SUNNY and AURORA
 * are their daytime homes.
 */
enum class AbrakLook { PARENT, TEEN, KID, SUNNY, AURORA }

@Composable
fun AbrakTheme(look: AbrakLook = AbrakLook.PARENT, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val family = remember { vazirmatn(ctx) }
    val scheme: ColorScheme = when (look) {
        AbrakLook.PARENT -> lightColorScheme(
            primary = Palette.Ink, onPrimary = Color.White, secondary = Palette.Green,
            background = Palette.Lavender, surface = Palette.Card, onSurface = Palette.Ink,
            onBackground = Palette.Ink, surfaceVariant = Palette.Ground, onSurfaceVariant = Palette.Sub,
            error = Color(0xFFB42323),
        )
        AbrakLook.TEEN -> darkColorScheme(
            primary = Color(0xFFF3F5FB), onPrimary = Palette.Night, secondary = Palette.Mint,
            background = Palette.Night, surface = Palette.NightCard, onSurface = Color(0xFFF3F5FB),
            onBackground = Color(0xFFF3F5FB), onSurfaceVariant = Palette.NightSub,
        )
        AbrakLook.KID -> darkColorScheme(
            primary = Palette.Sun, onPrimary = Palette.Sky, secondary = Palette.Moon,
            background = Palette.Sky, surface = Palette.SkyButton, onSurface = Color.White,
            onBackground = Color.White, onSurfaceVariant = Color(0xFFD5DBF5),
        )
        AbrakLook.AURORA -> darkColorScheme(
            primary = Palette.NeonPink, onPrimary = Color.White, secondary = Palette.NeonCyan,
            background = Palette.AuroraMid, surface = Color(0xFF3A2A86), onSurface = Color.White,
            onBackground = Color.White, surfaceVariant = Color(0xFF2E2470), onSurfaceVariant = Palette.AuroraSub,
        )
        AbrakLook.SUNNY -> lightColorScheme(
            primary = Palette.Lemon, onPrimary = Palette.Navy, secondary = Palette.Candy,
            background = Color(0xFFEEF3FF), surface = Color.White, onSurface = Palette.Navy,
            onBackground = Palette.Navy, surfaceVariant = Color(0xFFF1EEFF), onSurfaceVariant = Palette.NavySub,
            error = Color(0xFFD32F4F),
        )
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = scheme, typography = typography(family)) {
            // Text outside a Surface would otherwise default to black, which
            // vanished on the dark looks (e.g. the time in the ring).
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}
