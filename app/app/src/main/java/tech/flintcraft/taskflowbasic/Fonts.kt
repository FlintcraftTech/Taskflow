package tech.flintcraft.taskflowbasic

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Each font file holds every weight; this picks the ones the app uses out of it. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun family(file: Int, vararg weights: Int, extra: Array<FontVariation.Setting> = emptyArray()) = FontFamily(
    weights.map {
        Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it), *extra))
    }
)

/**
 * What a task says: Legible Sans, Alex's own font (github.com/its-coughfee/legible-sans). The file
 * holds one weight, Regular; the font also comes in Medium and Bold.
 */
val TaskFont = FontFamily(Font(R.font.legible_sans, FontWeight.Normal))

/** Everything else on screen: buttons, page names, labels. */
val InterfaceFont = family(R.font.atkinson_next, 400, 500, 700)

/** Task text is smaller than other body text (16). */
val TaskFontSize = 13.sp

/** The app's name, where it appears as a title: a plain book-style serif, in bold (700). */
val TitleFont = family(R.font.source_serif, 700)

/** The standard text sizes, all set in the interface font. */
val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = InterfaceFont),
        displayMedium = displayMedium.copy(fontFamily = InterfaceFont),
        displaySmall = displaySmall.copy(fontFamily = InterfaceFont),
        headlineLarge = headlineLarge.copy(fontFamily = InterfaceFont),
        headlineMedium = headlineMedium.copy(fontFamily = InterfaceFont),
        headlineSmall = headlineSmall.copy(fontFamily = InterfaceFont),
        titleLarge = titleLarge.copy(fontFamily = InterfaceFont),
        titleMedium = titleMedium.copy(fontFamily = InterfaceFont),
        titleSmall = titleSmall.copy(fontFamily = InterfaceFont),
        bodyLarge = bodyLarge.copy(fontFamily = InterfaceFont),
        bodyMedium = bodyMedium.copy(fontFamily = InterfaceFont),
        bodySmall = bodySmall.copy(fontFamily = InterfaceFont),
        labelLarge = labelLarge.copy(fontFamily = InterfaceFont),
        labelMedium = labelMedium.copy(fontFamily = InterfaceFont),
        labelSmall = labelSmall.copy(fontFamily = InterfaceFont),
    )
}
