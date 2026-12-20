package id.notula.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import id.notula.app.R
import id.notula.app.core.UiStrings
import java.util.concurrent.ConcurrentHashMap

data class FontChoice(
    val id: String,
    val title: String,
    val hint: String
)

object Fonts {

    val choices: List<FontChoice>
        get() = listOf(
            FontChoice("system", UiStrings.s280, UiStrings.s261),
            FontChoice("inter", "Inter", UiStrings.s206),
            FontChoice("poppins", "Poppins", UiStrings.s093),
            FontChoice("plusjakarta", "Plus Jakarta", UiStrings.s135),
            FontChoice("spacegrotesk", "Space Grotesk", UiStrings.s297),
            FontChoice("lexend", "Lexend", UiStrings.s073),
            FontChoice("rubik", "Rubik", UiStrings.s262),
            FontChoice("nunito", "Nunito", UiStrings.s154),
            FontChoice("quicksand", "Quicksand", UiStrings.s250),
            FontChoice("mono", "JetBrains Mono", UiStrings.s201),
            FontChoice("lora", "Lora", UiStrings.s275),
            FontChoice("merriweather", "Merriweather", UiStrings.s276),
            FontChoice("playfair", "Playfair Display", UiStrings.s274),
            FontChoice("caveat", "Caveat", UiStrings.s313)
        )

    private val weights = listOf(300, 400, 500, 600, 700)

    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun variable(res: Int): FontFamily = FontFamily(
        *weights.map { w ->
            Font(
                resId = res,
                weight = FontWeight(w),
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(w))
            )
        }.toTypedArray()
    )

    private val cache = ConcurrentHashMap<String, FontFamily>()

    fun family(id: String): FontFamily = cache.computeIfAbsent(id) {
        when (id) {
            "system" -> FontFamily.Default
            "inter" -> variable(R.font.inter)
            "poppins" -> FontFamily(
                Font(R.font.poppins_regular, FontWeight.Normal),
                Font(R.font.poppins_semibold, FontWeight.SemiBold),
                Font(R.font.poppins_semibold, FontWeight.Bold),
                Font(R.font.poppins_regular, FontWeight.Light),
                Font(R.font.poppins_regular, FontWeight.Medium)
            )
            "plusjakarta" -> variable(R.font.plus_jakarta_sans)
            "spacegrotesk" -> variable(R.font.space_grotesk)
            "lexend" -> variable(R.font.lexend)
            "rubik" -> variable(R.font.rubik)
            "nunito" -> variable(R.font.nunito)
            "quicksand" -> variable(R.font.quicksand)
            "mono" -> variable(R.font.jetbrains_mono)
            "lora" -> variable(R.font.lora)
            "merriweather" -> variable(R.font.merriweather)
            "playfair" -> variable(R.font.playfair_display)
            "caveat" -> variable(R.font.caveat)
            else -> FontFamily.Default
        }
    }

    fun resId(id: String): Int? = when (id) {
        "inter" -> R.font.inter
        "poppins" -> R.font.poppins_regular
        "plusjakarta" -> R.font.plus_jakarta_sans
        "spacegrotesk" -> R.font.space_grotesk
        "lexend" -> R.font.lexend
        "rubik" -> R.font.rubik
        "nunito" -> R.font.nunito
        "quicksand" -> R.font.quicksand
        "mono" -> R.font.jetbrains_mono
        "lora" -> R.font.lora
        "merriweather" -> R.font.merriweather
        "playfair" -> R.font.playfair_display
        "caveat" -> R.font.caveat
        else -> null
    }

    @Composable
    fun titleOf(id: String): String = choices.firstOrNull { it.id == id }?.title ?: UiStrings.s280
}
