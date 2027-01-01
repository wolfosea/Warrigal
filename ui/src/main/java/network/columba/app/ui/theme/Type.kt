package network.columba.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import network.columba.app.ui.R

private val BaseTypography =
    Typography(
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.5.sp,
            ),
        titleLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                letterSpacing = 0.sp,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.5.sp,
            ),
    )

/** Jost, the lettering of the Warrigal logo (SIL Open Font License). Other scripts fall back to the phone's font. */
val Jost =
    FontFamily(
        Font(R.font.jost_regular, FontWeight.Normal),
        Font(R.font.jost_medium, FontWeight.Medium),
        Font(R.font.jost_semibold, FontWeight.SemiBold),
        Font(R.font.jost_bold, FontWeight.Bold),
    )

val Typography =
    with(BaseTypography) {
        copy(
            displayLarge = displayLarge.copy(fontFamily = Jost),
            displayMedium = displayMedium.copy(fontFamily = Jost),
            displaySmall = displaySmall.copy(fontFamily = Jost),
            headlineLarge = headlineLarge.copy(fontFamily = Jost),
            headlineMedium = headlineMedium.copy(fontFamily = Jost),
            headlineSmall = headlineSmall.copy(fontFamily = Jost),
            titleLarge = titleLarge.copy(fontFamily = Jost),
            titleMedium = titleMedium.copy(fontFamily = Jost),
            titleSmall = titleSmall.copy(fontFamily = Jost),
            bodyLarge = bodyLarge.copy(fontFamily = Jost),
            bodyMedium = bodyMedium.copy(fontFamily = Jost),
            bodySmall = bodySmall.copy(fontFamily = Jost),
            labelLarge = labelLarge.copy(fontFamily = Jost),
            labelMedium = labelMedium.copy(fontFamily = Jost),
            labelSmall = labelSmall.copy(fontFamily = Jost),
        )
    }
