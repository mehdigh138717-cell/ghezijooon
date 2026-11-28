package ir.ghezijoon.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import ir.ghezijoon.app.R

object AppDesign {
    val font = FontFamily(
        Font(R.font.vazirmatn_regular, FontWeight.Normal),
        Font(R.font.vazirmatn_bold, FontWeight.Bold)
    )
    private fun TextStyle.withPersianFont() = copy(fontFamily = font)
    val typography: Typography = Typography().let { base ->
        base.copy(
            displayLarge = base.displayLarge.withPersianFont(), displayMedium = base.displayMedium.withPersianFont(), displaySmall = base.displaySmall.withPersianFont(),
            headlineLarge = base.headlineLarge.withPersianFont(), headlineMedium = base.headlineMedium.withPersianFont(), headlineSmall = base.headlineSmall.withPersianFont(),
            titleLarge = base.titleLarge.withPersianFont(), titleMedium = base.titleMedium.withPersianFont(), titleSmall = base.titleSmall.withPersianFont(),
            bodyLarge = base.bodyLarge.withPersianFont(), bodyMedium = base.bodyMedium.withPersianFont(), bodySmall = base.bodySmall.withPersianFont(),
            labelLarge = base.labelLarge.withPersianFont(), labelMedium = base.labelMedium.withPersianFont(), labelSmall = base.labelSmall.withPersianFont()
        )
    }
}
